import Foundation
import JavaScriptCore

enum ReaderAIDestination: Codable, Equatable {
    enum Source: String, Codable { case device, instance }

    case device(connectionID: UUID, destinationID: String, modelID: UUID, upstreamID: String)
    case instance(account: ServerAccount, modelID: String, destinationID: String)

    var source: Source {
        switch self {
        case .device: .device
        case .instance: .instance
        }
    }

    var destinationID: String {
        switch self {
        case .device(_, let destinationID, _, _), .instance(_, _, let destinationID): return destinationID
        }
    }
}

struct ReaderAIOption: Identifiable {
    let destination: ReaderAIDestination
    let name: String
    let connectionName: String

    var modelID: String? {
        switch destination {
        case .device(_, _, _, let upstreamID): return upstreamID
        case .instance(_, let modelID, _): return modelID
        }
    }

    var id: String {
        switch destination {
        case let .device(_, _, model, _): "device:\(model)"
        case let .instance(account, model, _): "instance:\(account.instance):\(account.id):\(model)"
        }
    }
}

enum ReaderAICommandChoice {
    case device(String)
    case instance(ServerAccount, String)
}

struct ReaderAIConversation: Codable, Identifiable {
    let id: String
    let scopeKey: String
    var destination: ReaderAIDestination
    var title: String? = nil
    var modelName: String?
    var messages: [ReaderAIMessage] = []
    var serverThreadID: String?
    var updatedAt: Int? = nil
    var settings: InstanceAIConversationSettings? = nil
    var pending: ReaderAIPending?
    var acknowledgement: String?
    var serverBacked: Bool = false
    var ownerScope: String?

    private enum CodingKeys: String, CodingKey {
        case id, scopeKey, destination, title, modelName, messages, serverThreadID, updatedAt, settings, pending, acknowledgement, serverBacked, ownerScope
    }

    init(id: String, scopeKey: String, destination: ReaderAIDestination, title: String? = nil,
         modelName: String? = nil, messages: [ReaderAIMessage] = [], serverThreadID: String? = nil,
         updatedAt: Int? = nil, settings: InstanceAIConversationSettings? = nil,
         pending: ReaderAIPending? = nil, acknowledgement: String? = nil, serverBacked: Bool = false) {
        self.id = id
        self.scopeKey = scopeKey
        self.destination = destination
        self.title = title
        self.modelName = modelName
        self.messages = messages
        self.serverThreadID = serverThreadID
        self.updatedAt = updatedAt
        self.settings = settings
        self.pending = pending
        self.acknowledgement = acknowledgement
        self.serverBacked = serverBacked
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        scopeKey = try c.decode(String.self, forKey: .scopeKey)
        destination = try c.decode(ReaderAIDestination.self, forKey: .destination)
        title = try c.decodeIfPresent(String.self, forKey: .title)
        modelName = try c.decodeIfPresent(String.self, forKey: .modelName)
        messages = try c.decodeIfPresent([ReaderAIMessage].self, forKey: .messages) ?? []
        serverThreadID = try c.decodeIfPresent(String.self, forKey: .serverThreadID)
        updatedAt = try c.decodeIfPresent(Int.self, forKey: .updatedAt)
        settings = try c.decodeIfPresent(InstanceAIConversationSettings.self, forKey: .settings)
        pending = try c.decodeIfPresent(ReaderAIPending.self, forKey: .pending)
        acknowledgement = try c.decodeIfPresent(String.self, forKey: .acknowledgement)
        ownerScope = try c.decodeIfPresent(String.self, forKey: .ownerScope)
        serverBacked = try c.decodeIfPresent(Bool.self, forKey: .serverBacked) ?? false
    }

    static func fromServerMessage(_ message: InstanceAIMessage) -> ReaderAIMessage {
        let role: ReaderAIMessage.Role = message.role == "user" ? .user : (message.role == "system" ? .system : .assistant)
        return ReaderAIMessage(
            id: message.id,
            role: role,
            revisionGroupId: message.revisionGroupId,
            revision: message.revision,
            content: message.content,
            context: message.retry?.context,
            citations: message.citations,
            receipt: message.context,
            events: message.events,
            retry: message.retry,
            aborted: message.aborted
        )
    }

    static func fromServerThread(_ thread: InstanceAIThread, scopeKey: String, account: ServerAccount, modelName: String?) -> ReaderAIConversation {
        let destination = ReaderAIDestination.instance(
            account: account,
            modelID: thread.settings.modelId ?? "",
            destinationID: thread.settings.destinationId ?? ""
        )
        return ReaderAIConversation(
            id: thread.id,
            scopeKey: scopeKey,
            destination: destination,
            title: thread.title,
            modelName: modelName,
            messages: [],
            serverThreadID: thread.id,
            updatedAt: thread.updatedAt,
            settings: InstanceAIConversationSettings(
                readingScope: thread.settings.readingScope,
                enabledTools: thread.settings.enabledTools,
                assistantModeId: thread.settings.assistantModeId ?? "assistant",
                destinationID: thread.settings.destinationId
            ),
            pending: nil,
            acknowledgement: nil,
            serverBacked: true
        )
    }

    static func fromServerThreadDetail(_ detail: InstanceAIThreadDetail, scopeKey: String, account: ServerAccount, modelName: String?) -> ReaderAIConversation {
        let destination = ReaderAIDestination.instance(
            account: account,
            modelID: detail.settings.modelId ?? "",
            destinationID: detail.settings.destinationId ?? ""
        )
        return ReaderAIConversation(
            id: detail.id,
            scopeKey: scopeKey,
            destination: destination,
            title: detail.title,
            modelName: modelName,
            messages: detail.messages.map(fromServerMessage),
            serverThreadID: detail.id,
            updatedAt: detail.updatedAt,
            settings: InstanceAIConversationSettings(
                readingScope: detail.settings.readingScope,
                enabledTools: detail.settings.enabledTools,
                assistantModeId: detail.settings.assistantModeId ?? "assistant",
                destinationID: detail.settings.destinationId
            ),
            pending: nil,
            acknowledgement: nil,
            serverBacked: true
        )
    }
}

struct ReaderAIPending: Codable {
    private enum CodingKeys: String, CodingKey {
        case id, message, instancePromptID, jobID, runID, readingScope, enabledTools, assistantModeID, assistantModePrompt, regenerate, editMessageID
    }

    let id: String
    let message: ReaderAIMessage
    let instancePromptID: String?
    var jobID: String?
    var runID: String? = nil
    var readingScope: String = "to_here"
    var enabledTools: [String] = ReaderAI.serverToolNames
    var assistantModeID: String?
    var assistantModePrompt: String?
    var regenerate: Bool? = nil
    var editMessageID: String? = nil

    init(id: String, message: ReaderAIMessage, instancePromptID: String?, jobID: String? = nil,
         runID: String? = nil, readingScope: String = "to_here",
         enabledTools: [String] = ReaderAI.serverToolNames, assistantModeID: String? = nil,
         assistantModePrompt: String? = nil, regenerate: Bool? = nil, editMessageID: String? = nil) {
        self.id = id
        self.message = message
        self.instancePromptID = instancePromptID
        self.jobID = jobID
        self.runID = runID
        self.readingScope = readingScope
        self.enabledTools = enabledTools
        self.assistantModeID = assistantModeID
        self.assistantModePrompt = assistantModePrompt
        self.regenerate = regenerate
        self.editMessageID = editMessageID
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        message = try c.decode(ReaderAIMessage.self, forKey: .message)
        instancePromptID = try c.decodeIfPresent(String.self, forKey: .instancePromptID)
        jobID = try c.decodeIfPresent(String.self, forKey: .jobID)
        runID = try c.decodeIfPresent(String.self, forKey: .runID)
        readingScope = try c.decodeIfPresent(String.self, forKey: .readingScope) ?? "to_here"
        enabledTools = try c.decodeIfPresent([String].self, forKey: .enabledTools) ?? ReaderAI.serverToolNames
        assistantModeID = try c.decodeIfPresent(String.self, forKey: .assistantModeID)
        assistantModePrompt = try c.decodeIfPresent(String.self, forKey: .assistantModePrompt)
        regenerate = try c.decodeIfPresent(Bool.self, forKey: .regenerate)
        editMessageID = try c.decodeIfPresent(String.self, forKey: .editMessageID)
    }
}

extension ReadingContent {
    var isDeviceAIContent: Bool {
        if case .device = self { return true }
        return false
    }

    var readerAIKey: String { Self.hash([positionKey]) }
}

final class ReaderAI {
    nonisolated static let localToolNames = ["get_book_toc", "get_chapter_content", "search_book"]
    nonisolated static let serverToolNames = localToolNames + ["list_annotations", "search_annotations"]

    private static func accountScope(_ account: ServerAccount) -> String {
        ReadingContent.hash([account.instance.absoluteString, account.id])
    }

    private static func deviceDialect(_ provider: String) -> DeviceAIConnection.Dialect? {
        switch provider {
        case "anthropic": return .anthropic
        case "gemini": return .gemini
        case "ollama": return .ollama
        case "openai", "deepseek", "qwen", "glm", "moonshot", "openrouter", "siliconflow", "minimax", "mimo", "lmstudio": return .openAI
        default: return nil
        }
    }

    private static func deviceEndpoint(provider: String, configured: String?) -> URL? {
        let fallback: [String: String] = [
            "openai": "https://api.openai.com/v1",
            "anthropic": "https://api.anthropic.com",
            "gemini": "https://generativelanguage.googleapis.com",
            "deepseek": "https://api.deepseek.com/v1",
            "qwen": "https://dashscope.aliyuncs.com/compatible-mode/v1",
            "glm": "https://open.bigmodel.cn/api/paas/v4",
            "moonshot": "https://api.moonshot.cn/v1",
            "openrouter": "https://openrouter.ai/api/v1",
            "siliconflow": "https://api.siliconflow.cn/v1",
            "minimax": "https://api.minimaxi.com/v1",
            "mimo": "https://api.xiaomimimo.com/v1",
            "ollama": "http://localhost:11434",
            "lmstudio": "http://localhost:1234/v1",
        ]
        let value = configured?.trimmingCharacters(in: .whitespacesAndNewlines)
        let resolved = value.flatMap { $0.isEmpty ? nil : $0 } ?? fallback[provider] ?? ""
        return URL(string: resolved)
    }

    private struct State: Codable {
        var connections: [DeviceAIConnection] = []
        var models: [DeviceAIModel] = []
        var commands: [ReaderAICommand] = []
        var commandsSeeded: Bool?
        var assistantModes: [InstanceAIMode] = []
        var conversations: [ReaderAIConversation] = []
        var preferredSource: ReaderAIDestination.Source?
        var preferredDeviceModel: UUID?

        init() {}

        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            connections = try c.decodeIfPresent([DeviceAIConnection].self, forKey: .connections) ?? []
            models = try c.decodeIfPresent([DeviceAIModel].self, forKey: .models) ?? []
            commands = try c.decodeIfPresent([ReaderAICommand].self, forKey: .commands) ?? []
            commandsSeeded = try c.decodeIfPresent(Bool.self, forKey: .commandsSeeded)
            assistantModes = try c.decodeIfPresent([InstanceAIMode].self, forKey: .assistantModes) ?? []
            conversations = try c.decodeIfPresent([ReaderAIConversation].self, forKey: .conversations) ?? []
            preferredSource = try c.decodeIfPresent(ReaderAIDestination.Source.self, forKey: .preferredSource)
            preferredDeviceModel = try c.decodeIfPresent(UUID.self, forKey: .preferredDeviceModel)
        }
    }

    static let builtInCommands: [ReaderAICommand] = [
        ReaderAICommand(
            id: "explain-selection",
            name: "解释这段",
            prompt: "请解释以下内容，并说明其中的关键概念和隐含信息。\n\n内容：\n{SELTEXT}",
            scope: .selection,
            enabled: true,
            order: 10,
            builtIn: true
        ),
        ReaderAICommand(
            id: "translate-selection",
            name: "翻译这段",
            prompt: "请翻译以下内容；处理好指代、语气和专有名词，保留原意，不要擅自补充信息。\n\n待翻译内容：\n{SELTEXT}",
            scope: .selection,
            enabled: true,
            order: 20,
            builtIn: true
        ),
        ReaderAICommand(
            id: "summarize-selection",
            name: "概括这段",
            prompt: "请概括以下内容，提炼主要信息和关键细节；只根据提供的内容回答，不要补充未出现的事实。\n\n内容：\n{SELTEXT}",
            scope: .selection,
            enabled: true,
            order: 30,
            builtIn: true
        ),
        ReaderAICommand(
            id: "questions-selection",
            name: "提出问题",
            prompt: "请围绕以下内容提出 3—5 个有助于理解和思考的问题，并简要说明每个问题关注的文本线索。\n\n内容：\n{SELTEXT}",
            scope: .selection,
            enabled: true,
            order: 40,
            builtIn: true
        ),
        ReaderAICommand(
            id: "summarize-chapter",
            name: "总结当前章节",
            prompt: "请根据下面提供的当前章节正文，梳理主要情节、人物关系和关键线索；只依据这段正文回答，不要补充未提供的内容。\n\n当前章节正文：\n{CHAPTER}",
            scope: .reading,
            enabled: true,
            order: 50,
            builtIn: true
        ),
    ]

    static let builtInAssistantModes: [InstanceAIMode] = [
        InstanceAIMode(id: "assistant", name: "助理", prompt: "你是一个可靠的阅读助手。请根据提供的书籍内容回答，区分原文依据和推断。", builtIn: true)
    ]

    static let shared = ReaderAI(directory: .applicationSupportDirectory.appending(component: "BookDock"))

    private let file: URL
    private let provider = DeviceAIProvider()
    private var active = Set<String>()
    private struct LocalAnswer: Decodable {
        let content: String
        let citations: [InstanceAICitation]
        let receipt: InstanceAIReceipt
    }

    private var localRequests: [String: Task<LocalAnswer, Error>] = [:]
    private var executorScope: String?
    private var localBookToolExecutor: ((String, [String: Any], String) async throws -> String)?

    init(directory: URL) {
        file = directory.appending(component: "reader-ai.json")
    }

    func setLocalBookToolExecutor(for content: ReadingContent, _ executor: ((String, [String: Any], String) async throws -> String)?) {
        guard executor != nil || executorScope == content.readerAIKey else { return }
        executorScope = executor == nil ? nil : content.readerAIKey
        localBookToolExecutor = executor
    }

    private func read() throws -> State {
        do {
            return try JSONDecoder().decode(State.self, from: Data(contentsOf: file))
        } catch let error as CocoaError where error.code == .fileReadNoSuchFile {
            return State()
        }
    }

    // Resolve legacy owners while the original connection still exists.
    private func bindOwners(_ state: inout State) {
        for index in state.conversations.indices {
            let conversation = state.conversations[index]
            guard conversation.ownerScope == nil || conversation.ownerScope == "device" else { continue }
            switch conversation.destination {
            case let .instance(account, _, _):
                state.conversations[index].ownerScope = Self.accountScope(account)
            case let .device(id, _, _, _):
                guard let connection = state.connections.first(where: { $0.id == id }) else { continue }
                state.conversations[index].ownerScope = connection.accountScope ?? "device"
            }
        }
    }

    private func update(_ edit: (inout State) throws -> Void) throws {
        var state = try read()
        bindOwners(&state)
        try edit(&state)
        bindOwners(&state)
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        try JSONEncoder().encode(state).write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    func deviceConfiguration() throws -> (connections: [DeviceAIConnection], models: [DeviceAIModel], commands: [ReaderAICommand]) {
        let state = try read()
        return (state.connections, state.models, resolvedCommands(in: state))
    }

    func syncPersonalConnections(configuration: InstanceAIConfiguration, account: ServerAccount, server: BookDockServer) async {
        let scope = Self.accountScope(account)
        let personal = configuration.connections.filter(\.mine)
        let personalIDs = Set(personal.map(\.id))
        for connection in personal {
            guard let dialect = Self.deviceDialect(connection.provider),
                  let endpoint = Self.deviceEndpoint(provider: connection.provider, configured: connection.baseUrl) else { continue }
            do {
                let credential = try await server.aiDeviceCredential(connection.id)
                let key = credential.apiKey
                var syncedConnection: DeviceAIConnection
                let state = try read()
                if let existing = state.connections.first(where: { $0.remoteID == connection.id && $0.accountScope == scope }) {
                    syncedConnection = existing
                    syncedConnection.name = connection.name
                    syncedConnection.dialect = dialect
                    syncedConnection.endpoint = endpoint
                } else {
                    syncedConnection = DeviceAIConnection(name: connection.name, dialect: dialect, endpoint: endpoint,
                                                          remoteID: connection.id, accountScope: scope)
                }
                try saveConnection(syncedConnection)
                try setCredential(key, connectionID: syncedConnection.id)
                let remoteModels = configuration.models.filter { $0.connectionId == connection.id && $0.capabilities?.embedding != true }
                let remoteByUpstreamID = Dictionary(remoteModels.map { ($0.upstreamModelId, $0) }, uniquingKeysWith: { first, _ in first })
                let localModels = try read().models.filter { $0.connectionID == syncedConnection.id }
                for localModel in localModels {
                    guard let remoteModel = remoteByUpstreamID[localModel.upstreamID] else {
                        try deleteModel(localModel.id)
                        continue
                    }
                    try saveModel(DeviceAIModel(id: localModel.id, connectionID: syncedConnection.id,
                                                name: remoteModel.name, upstreamID: remoteModel.upstreamModelId,
                                                enabled: localModel.enabled, remoteEnabled: remoteModel.enabled))
                }
                let localUpstreamIDs = Set(localModels.map(\.upstreamID))
                for remoteModel in remoteModels where !localUpstreamIDs.contains(remoteModel.upstreamModelId) {
                    try saveModel(DeviceAIModel(connectionID: syncedConnection.id, name: remoteModel.name,
                                                upstreamID: remoteModel.upstreamModelId, enabled: true,
                                                remoteEnabled: remoteModel.enabled))
                }
            } catch {
                continue
            }
        }
        let state = try? read()
        for stale in state?.connections ?? [] where stale.accountScope == scope && !personalIDs.contains(stale.remoteID ?? "") {
            try? deleteConnection(stale.id)
        }
    }

    func clearPersonalConnections(for account: ServerAccount) throws {
        let scope = Self.accountScope(account)
        let ids = try read().connections.filter { $0.accountScope == scope }.map(\.id)
        for id in ids { try deleteConnection(id) }
    }

    func effectiveDeviceCommands() throws -> [ReaderAICommand] {
        resolvedCommands(in: try read())
    }

    func effectiveDeviceAssistantModes() throws -> [InstanceAIMode] {
        let state = try read()
        return state.assistantModes.isEmpty ? Self.builtInAssistantModes : state.assistantModes
    }

    @discardableResult
    func saveDeviceAssistantModes(customModes: [InstanceAIMode], defaultMode: InstanceAIMode? = nil,
                                  resetDefault: Bool = false) throws -> [InstanceAIMode] {
        let fallback = defaultMode ?? Self.builtInAssistantModes[0]
        let custom = customModes.filter { !$0.builtIn && !$0.id.isEmpty }
        let modes = resetDefault ? custom + [Self.builtInAssistantModes[0]] : [fallback] + custom
        try update { state in state.assistantModes = modes }
        return modes
    }

    func hasMissingBuiltInCommands() throws -> Bool {
        let existing = Set(try effectiveDeviceCommands().map(\.id))
        return Self.builtInCommands.contains { !existing.contains($0.id) }
    }

    @discardableResult
    func restoreBuiltInCommands() throws -> Int {
        var added = 0
        try update { state in
            ensureCommandsSeeded(&state)
            let existing = Set(state.commands.map(\.id))
            for seed in Self.builtInCommands where !existing.contains(seed.id) {
                state.commands.append(seed)
                added += 1
            }
        }
        return added
    }

    private func resolvedCommands(in state: State) -> [ReaderAICommand] {
        if state.commandsSeeded != true && state.commands.isEmpty {
            return Self.builtInCommands
        }
        return state.commands
    }

    private func ensureCommandsSeeded(_ state: inout State) {
        if state.commandsSeeded != true && state.commands.isEmpty {
            state.commands = Self.builtInCommands
        }
        state.commandsSeeded = true
    }

    func saveConnection(_ connection: DeviceAIConnection) throws {
        try connection.validate()
        try update { state in
            if let index = state.connections.firstIndex(where: { $0.id == connection.id }) {
                let previous = state.connections[index]
                if previous.destination != connection.destination {
                    try provider.setCredential(nil, for: previous)
                }
                state.connections[index] = connection
            } else {
                state.connections.append(connection)
            }
        }
    }

    func setCredential(_ key: String?, connectionID: UUID) throws {
        guard let connection = try read().connections.first(where: { $0.id == connectionID }) else {
            throw ReaderServiceError.unavailable
        }
        try provider.setCredential(key, for: connection)
    }

    func hasCredential(connectionID: UUID) throws -> Bool {
        guard let connection = try read().connections.first(where: { $0.id == connectionID }) else {
            throw ReaderServiceError.unavailable
        }
        return try provider.hasCredential(for: connection)
    }

    func deleteConnection(_ id: UUID) throws {
        try update { state in
            guard let connection = state.connections.first(where: { $0.id == id }) else { return }
            try provider.setCredential(nil, for: connection)
            state.connections.removeAll { $0.id == id }
            state.models.removeAll { $0.connectionID == id }
        }
    }

    func discoverModels(connectionID: UUID) async throws -> [String] {
        guard let connection = try read().connections.first(where: { $0.id == connectionID }) else {
            throw ReaderServiceError.unavailable
        }
        let models = try await provider.discover(connection)
        guard try read().connections.contains(where: { $0.destination == connection.destination }) else {
            throw ReaderServiceError.unavailable
        }
        return models
    }

    func testModel(_ id: UUID) async throws {
        let state = try read()
        guard let model = state.models.first(where: { $0.id == id }),
              let connection = state.connections.first(where: { $0.id == model.connectionID }) else {
            throw ReaderServiceError.unavailable
        }
        _ = try await provider.chat([ReaderAIMessage(role: .user, content: "Reply with OK.")],
                                    model: model.upstreamID, connection: connection)
    }

    func saveModel(_ model: DeviceAIModel) throws {
        guard !model.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              !model.upstreamID.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              model.upstreamID.utf16.count <= 200 else { throw ReaderServiceError.invalidInput }
        try update { state in
            guard state.connections.contains(where: { $0.id == model.connectionID }) else { throw ReaderServiceError.unavailable }
            state.models.removeAll { $0.id == model.id }
            state.models.append(model)
        }
    }

    func deleteModel(_ id: UUID) throws {
        try update { $0.models.removeAll { $0.id == id } }
    }

    func saveCommand(_ command: ReaderAICommand) throws {
        guard !command.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              !command.prompt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              command.name.utf16.count <= 80, command.prompt.utf16.count <= 20_000 else {
            throw ReaderServiceError.invalidInput
        }
        try update { state in
            ensureCommandsSeeded(&state)
            if let index = state.commands.firstIndex(where: { $0.id == command.id }) {
                state.commands[index] = command
            } else {
                state.commands.append(command)
            }
        }
    }

    func deleteCommand(_ id: String) throws {
        try update { state in
            ensureCommandsSeeded(&state)
            state.commands.removeAll { $0.id == id }
        }
    }

    func deviceOptions(account: ServerAccount? = nil) throws -> [ReaderAIOption] {
        let state = try read()
        let scope = account.map(Self.accountScope)
        return try state.models.compactMap { model in
            guard model.enabled, model.remoteEnabled != false,
                  let connection = state.connections.first(where: { $0.id == model.connectionID }) else { return nil }
            guard connection.accountScope == nil || connection.accountScope == scope else { return nil }
            let hasKey = connection.dialect == .ollama ? true : (try provider.hasCredential(for: connection))
            guard hasKey else { return nil }
            return ReaderAIOption(destination: .device(connectionID: connection.id, destinationID: connection.destination,
                                                       modelID: model.id, upstreamID: model.upstreamID),
                                  name: model.name, connectionName: connection.name)
        }
    }

    func instanceOptions(status: InstanceAIStatus, account: ServerAccount) -> [ReaderAIOption] {
        status.models.compactMap { model in
            guard model.enabled, model.capabilities?.embedding != true,
                  let destination = model.destinationId, destination.count == 64 else { return nil }
            return ReaderAIOption(destination: .instance(account: account, modelID: model.id, destinationID: destination),
                                  name: model.name, connectionName: model.connectionName)
        }
    }

    func defaultOption(content: ReadingContent, device: [ReaderAIOption], instance: [ReaderAIOption],
                       lastInstanceModel: String?, awaitingInstance: Bool = false) throws -> ReaderAIOption? {
        let state = try read()
        let deviceDefault = device.first { option in
            if case let .device(_, _, id, _) = option.destination { return state.preferredDeviceModel == id }
            return false
        } ?? device.first
        let instanceDefault = instance.first { option in
            if case let .instance(_, id, _) = option.destination { return lastInstanceModel == id }
            return false
        } ?? instance.first
        if case .device = content {
            return deviceDefault ?? instanceDefault
        }
        switch state.preferredSource {
        case .device: return deviceDefault ?? instanceDefault
        case .instance, nil: return instanceDefault ?? (awaitingInstance ? nil : deviceDefault)
        }
    }

    func ensureConversation(_ conversation: ReaderAIConversation, option: ReaderAIOption) throws -> ReaderAIConversation {
        guard option.destination == conversation.destination else { throw ReaderServiceError.unavailable }
        var resolved: ReaderAIConversation?
        try update { state in
            if let index = state.conversations.firstIndex(where: { existing in
                existing.id == conversation.id
                    || (conversation.serverThreadID != nil && existing.serverThreadID == conversation.serverThreadID)
            }) {
                state.conversations[index].destination = option.destination
                state.conversations[index].modelName = option.name
                if let threadID = conversation.serverThreadID {
                    state.conversations[index].serverThreadID = threadID
                }
                state.conversations[index].serverBacked = conversation.serverBacked
                resolved = state.conversations[index]
            } else {
                let tracked = ReaderAIConversation(
                    id: conversation.id,
                    scopeKey: conversation.scopeKey,
                    destination: option.destination,
                    title: conversation.title,
                    modelName: option.name,
                    messages: conversation.serverBacked ? [] : conversation.messages,
                    serverThreadID: conversation.serverThreadID,
                    updatedAt: conversation.updatedAt,
                    settings: conversation.settings,
                    pending: nil,
                    acknowledgement: nil,
                    serverBacked: conversation.serverBacked
                )
                state.conversations.append(tracked)
                resolved = tracked
            }
        }
        guard let resolved else { throw ReaderServiceError.unavailable }
        return resolved
    }

    func createConversation(content: ReadingContent, option: ReaderAIOption, explicitlySelected: Bool) throws -> ReaderAIConversation {
        let conversation = ReaderAIConversation(
            id: UUID().uuidString, scopeKey: content.readerAIKey, destination: option.destination, modelName: option.name
        )
        try update { state in
            state.conversations.append(conversation)
            if explicitlySelected {
                state.preferredSource = option.destination.source
                if case let .device(_, _, modelID, _) = option.destination { state.preferredDeviceModel = modelID }
            }
        }
        return conversation
    }

    func conversations(content: ReadingContent, account: ServerAccount?) throws -> [ReaderAIConversation] {
        let scope = account.map(Self.accountScope)
        let state = try read()
        return state.conversations.reversed().filter { conversation in
            guard conversation.scopeKey == content.readerAIKey else { return false }
            if let owner = conversation.ownerScope, owner != "device", owner != scope { return false }
            if case let .instance(bound, _, _) = conversation.destination { return bound == account }
            if case let .device(connectionID, _, _, _) = conversation.destination {
                guard let connection = state.connections.first(where: { $0.id == connectionID }) else {
                    return conversation.ownerScope != nil
                }
                return connection.accountScope == nil || connection.accountScope == scope
            }
            return true
        }
    }

    /// Active thread memory expires after 4 hours of inactivity so returning later starts fresh.
    static let sessionResumeWindow: TimeInterval = 4 * 60 * 60

    private func lastActiveThreadKey(content: ReadingContent, account: ServerAccount?) -> String {
        let scope = account.map { "\($0.instance.absoluteString)|\($0.id)" } ?? "device"
        return "reader.ai.lastThread.\(scope).\(content.readerAIKey)"
    }

    private func lastActiveThreadUpdatedAtKey(content: ReadingContent, account: ServerAccount?) -> String {
        let scope = account.map { "\($0.instance.absoluteString)|\($0.id)" } ?? "device"
        return "reader.ai.lastThreadUpdatedAt.\(scope).\(content.readerAIKey)"
    }

    func lastActiveConversationID(content: ReadingContent, account: ServerAccount?, now: Date = Date()) -> String? {
        guard let id = UserDefaults.standard.string(forKey: lastActiveThreadKey(content: content, account: account)),
              !id.isEmpty else {
            return nil
        }
        let updatedAtKey = lastActiveThreadUpdatedAtKey(content: content, account: account)
        if let updatedAt = UserDefaults.standard.object(forKey: updatedAtKey) as? Double,
           now.timeIntervalSince1970 - updatedAt > Self.sessionResumeWindow {
            return nil
        }
        return id
    }

    func setLastActiveConversationID(_ id: String?, content: ReadingContent, account: ServerAccount?, now: Date = Date()) {
        let key = lastActiveThreadKey(content: content, account: account)
        let updatedAtKey = lastActiveThreadUpdatedAtKey(content: content, account: account)
        if let id, !id.isEmpty {
            UserDefaults.standard.set(id, forKey: key)
            UserDefaults.standard.set(now.timeIntervalSince1970, forKey: updatedAtKey)
        } else {
            UserDefaults.standard.removeObject(forKey: key)
            UserDefaults.standard.removeObject(forKey: updatedAtKey)
        }
    }

    struct PanelMemory: Codable {
        var inputText: String = ""
        var selectedChapterIndices: [Int] = []
        var attachedSelection: ReaderAnchor? = nil
    }

    private func panelMemoryKey(content: ReadingContent, account: ServerAccount?) -> String {
        let scope = account.map { "\($0.instance.absoluteString)|\($0.id)" } ?? "device"
        return "reader.ai.panelMemory.\(scope).\(content.readerAIKey)"
    }

    func panelMemory(content: ReadingContent, account: ServerAccount?) -> PanelMemory {
        guard let data = UserDefaults.standard.data(forKey: panelMemoryKey(content: content, account: account)),
              let memory = try? JSONDecoder().decode(PanelMemory.self, from: data) else {
            return PanelMemory()
        }
        return memory
    }

    struct PanelSettings: Codable {
        var readingScope: String = "to_here"
        var enabledTools: [String] = ReaderAI.serverToolNames
        var assistantModeID: String = "assistant"
    }

    private func panelSettingsKey(account: ServerAccount?) -> String {
        let scope = account.map { "\($0.instance.absoluteString)|\($0.id)" } ?? "device"
        return "reader.ai.panelSettings.\(scope)"
    }

    func panelSettings(account: ServerAccount?) -> PanelSettings {
        guard let data = UserDefaults.standard.data(forKey: panelSettingsKey(account: account)),
              let settings = try? JSONDecoder().decode(PanelSettings.self, from: data) else { return PanelSettings() }
        return settings
    }

    func savePanelSettings(_ settings: PanelSettings, account: ServerAccount?) {
        guard let data = try? JSONEncoder().encode(settings) else { return }
        UserDefaults.standard.set(data, forKey: panelSettingsKey(account: account))
    }

    func savePanelMemory(_ memory: PanelMemory, content: ReadingContent, account: ServerAccount?) {
        let key = panelMemoryKey(content: content, account: account)
        if memory.inputText.isEmpty && memory.selectedChapterIndices.isEmpty && memory.attachedSelection == nil {
            UserDefaults.standard.removeObject(forKey: key)
            return
        }
        if let data = try? JSONEncoder().encode(memory) {
            UserDefaults.standard.set(data, forKey: key)
        }
    }

    @MainActor
    func cachedServerThreads(content: ReadingContent, server: BookDockServer, options: [ReaderAIOption] = []) -> [ReaderAIConversation]? {
        guard case .server = content, let account = server.account,
              let threads = server.cachedAIThreads(content: content) else { return nil }
        return threads.map { thread in
            let modelName = options.first {
                if case let .instance(bound, modelID, _) = $0.destination {
                    return bound == account && modelID == thread.settings.modelId
                }
                return false
            }?.name
            return ReaderAIConversation.fromServerThread(thread, scopeKey: content.readerAIKey, account: account, modelName: modelName)
        }
    }

    @MainActor
    func cachedServerThread(threadID: String, content: ReadingContent, server: BookDockServer, options: [ReaderAIOption] = []) -> ReaderAIConversation? {
        guard case .server = content, let account = server.account,
              let detail = server.cachedAIThread(threadID) else { return nil }
        let modelName = options.first {
            if case let .instance(bound, modelID, _) = $0.destination {
                return bound == account && modelID == detail.settings.modelId
            }
            return false
        }?.name
        return ReaderAIConversation.fromServerThreadDetail(detail, scopeKey: content.readerAIKey, account: account, modelName: modelName)
    }

    func serverThreads(content: ReadingContent, server: BookDockServer, options: [ReaderAIOption] = [], force: Bool = false) async throws -> [ReaderAIConversation] {
        guard case .server = content, let account = server.account else { return [] }
        let threads = try await server.aiThreads(content: content, force: force)
        return threads.map { thread in
            let modelName = options.first {
                if case let .instance(bound, modelID, _) = $0.destination {
                    return bound == account && modelID == thread.settings.modelId
                }
                return false
            }?.name
            return ReaderAIConversation.fromServerThread(thread, scopeKey: content.readerAIKey, account: account, modelName: modelName)
        }
    }

    func restoreServerThread(threadID: String, content: ReadingContent, server: BookDockServer, options: [ReaderAIOption] = [], force: Bool = false) async throws -> ReaderAIConversation {
        guard case .server = content, let account = server.account else { throw ReaderServiceError.unavailable }
        let detail = try await server.aiThread(threadID, force: force)
        let modelName = options.first {
            if case let .instance(bound, modelID, _) = $0.destination {
                return bound == account && modelID == detail.settings.modelId
            }
            return false
        }?.name
        return ReaderAIConversation.fromServerThreadDetail(detail, scopeKey: content.readerAIKey, account: account, modelName: modelName)
    }

    func deleteServerThread(threadID: String, server: BookDockServer) async throws {
        try await server.deleteAIThread(threadID)
    }

    func revisions(threadID: String, messageID: String, server: BookDockServer) async throws -> [InstanceAIMessageRevision] {
        try await server.aiMessageRevisions(threadID: threadID, messageID: messageID)
    }

    func selectRevision(threadID: String, messageID: String, server: BookDockServer) async throws -> InstanceAIMessageRevision {
        try await server.selectAIMessageRevision(threadID: threadID, messageID: messageID)
    }

    func selectLocalRevision(conversationID: String, revisionID: String, content: ReadingContent) throws -> ReaderAIConversation {
        try changeConversation(conversationID) { conversation in
            guard let target = conversation.messages.first(where: { $0.id == revisionID && $0.role == .assistant }),
                  let groupID = target.revisionGroupId else { throw ReaderServiceError.unavailable }
            for index in conversation.messages.indices {
                if conversation.messages[index].role == .assistant && conversation.messages[index].revisionGroupId == groupID {
                    conversation.messages[index].selected = (conversation.messages[index].id == revisionID)
                }
            }
        }
    }

    func updateLocalConversationSettings(conversationID: String, settings: InstanceAIConversationSettings) throws {
        try changeConversation(conversationID) { conversation in
            conversation.settings = settings
        }
    }

    func renameLocalConversation(conversationID: String, title: String) throws {
        try changeConversation(conversationID) { conversation in
            conversation.title = title
        }
    }

    func regenerate(conversation: ReaderAIConversation, content: ReadingContent, server: BookDockServer,
                    onUpdate: (InstanceAIJob) -> Void = { _ in }) async throws -> ReaderAIConversation {
        guard case .server = content,
              let threadID = conversation.serverThreadID,
              case let .instance(account, _, _) = conversation.destination,
              server.account == account,
              let lastUser = conversation.messages.last(where: { $0.role == .user }),
              let recipe = lastUser.retry else {
            throw ReaderServiceError.unavailable
        }
        guard active.insert(conversation.id).inserted else { throw ReaderServiceError.busy }
        defer { active.remove(conversation.id) }
        let pending = ReaderAIPending(
            id: UUID().uuidString,
            message: ReaderAIMessage(role: .user, content: lastUser.content, context: recipe.context),
            instancePromptID: nil,
            runID: nil,
            readingScope: recipe.readingScope,
            enabledTools: recipe.enabledTools,
            assistantModeID: recipe.assistantModeId,
            assistantModePrompt: recipe.assistantModePrompt,
            regenerate: true,
            editMessageID: nil
        )
        var job = try await server.createAIJob(conversation: conversation, pending: pending, content: content)
        while true {
            guard server.account == account, job.clientRequestId == pending.id else { throw ReaderServiceError.invalidResponse }
            onUpdate(job)
            if job.state != .running { break }
            try await Task.sleep(for: .milliseconds(700))
            job = try await server.aiJob(job.id)
        }
        try? await server.acknowledgeAIJob(job.id)
        if job.state != .completed {
            if let error = job.error { throw error }
            throw CancellationError()
        }
        let detail = try await server.aiThread(threadID, force: true)
        return ReaderAIConversation.fromServerThreadDetail(detail, scopeKey: content.readerAIKey, account: account, modelName: conversation.modelName)
    }

    func regenerateLocal(conversation: ReaderAIConversation, content: ReadingContent, server: BookDockServer?,
                         assistantModeID: String? = nil, assistantModePrompt: String? = nil,
                         onUpdate: (InstanceAIJob) -> Void) async throws -> ReaderAIConversation {
        guard conversation.destination.source == .device || content.isDeviceAIContent,
              let lastUser = conversation.messages.last(where: { $0.role == .user }),
              let recipe = lastUser.retry else { throw ReaderServiceError.unavailable }
        guard active.insert(conversation.id).inserted else { throw ReaderServiceError.busy }
        defer { active.remove(conversation.id) }
        let pending = ReaderAIPending(id: UUID().uuidString,
                                      message: ReaderAIMessage(role: .user, content: lastUser.content, context: recipe.context),
                                      instancePromptID: nil, readingScope: recipe.readingScope,
                                      enabledTools: recipe.enabledTools, assistantModeID: assistantModeID ?? recipe.assistantModeId,
                                      assistantModePrompt: assistantModePrompt ?? recipe.assistantModePrompt,
                                      regenerate: true)
        let staged = try changeConversation(conversation.id) { $0.pending = pending }
        return try await perform(staged, content: content, server: server, onUpdate: onUpdate)
    }

    func editAndRegenerate(conversation: ReaderAIConversation, messageID: String, newPrompt: String,
                           content: ReadingContent, server: BookDockServer,
                           onUpdate: (InstanceAIJob) -> Void = { _ in }) async throws -> ReaderAIConversation {
        let trimmed = newPrompt.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, trimmed.utf16.count <= 50_000 else { throw ReaderServiceError.invalidInput }
        guard case .server = content,
              let threadID = conversation.serverThreadID,
              case let .instance(account, _, _) = conversation.destination,
              server.account == account,
              let target = conversation.messages.first(where: { $0.id == messageID && $0.role == .user }),
              let recipe = target.retry else {
            throw ReaderServiceError.unavailable
        }
        guard active.insert(conversation.id).inserted else { throw ReaderServiceError.busy }
        defer { active.remove(conversation.id) }
        let pending = ReaderAIPending(
            id: UUID().uuidString,
            message: ReaderAIMessage(role: .user, content: trimmed, context: recipe.context),
            instancePromptID: nil,
            runID: nil,
            readingScope: recipe.readingScope,
            enabledTools: recipe.enabledTools,
            assistantModeID: recipe.assistantModeId,
            assistantModePrompt: recipe.assistantModePrompt,
            regenerate: nil,
            editMessageID: messageID
        )
        var job = try await server.createAIJob(conversation: conversation, pending: pending, content: content)
        while true {
            guard server.account == account, job.clientRequestId == pending.id else { throw ReaderServiceError.invalidResponse }
            onUpdate(job)
            if job.state != .running { break }
            try await Task.sleep(for: .milliseconds(700))
            job = try await server.aiJob(job.id)
        }
        try? await server.acknowledgeAIJob(job.id)
        if job.state != .completed {
            if let error = job.error { throw error }
            throw CancellationError()
        }
        let detail = try await server.aiThread(threadID, force: true)
        return ReaderAIConversation.fromServerThreadDetail(detail, scopeKey: content.readerAIKey, account: account, modelName: conversation.modelName)
    }

    func editLocalAndRegenerate(conversation: ReaderAIConversation, messageID: String, newPrompt: String,
                                content: ReadingContent, server: BookDockServer?, assistantModeID: String? = nil,
                                assistantModePrompt: String? = nil, onUpdate: (InstanceAIJob) -> Void) async throws -> ReaderAIConversation {
        let trimmed = newPrompt.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, let target = conversation.messages.first(where: { $0.id == messageID && $0.role == .user }),
              let recipe = target.retry else { throw ReaderServiceError.unavailable }
        guard active.insert(conversation.id).inserted else { throw ReaderServiceError.busy }
        defer { active.remove(conversation.id) }
        let pending = ReaderAIPending(id: UUID().uuidString,
                                      message: ReaderAIMessage(id: messageID, role: .user, content: trimmed, context: target.context),
                                      instancePromptID: nil, readingScope: recipe.readingScope,
                                      enabledTools: recipe.enabledTools, assistantModeID: assistantModeID ?? recipe.assistantModeId,
                                      assistantModePrompt: assistantModePrompt ?? recipe.assistantModePrompt,
                                      editMessageID: messageID)
        let staged = try changeConversation(conversation.id) { $0.pending = pending }
        return try await perform(staged, content: content, server: server, onUpdate: onUpdate)
    }

    func switchModel(conversation: ReaderAIConversation, to option: ReaderAIOption) throws -> ReaderAIConversation {
        var updated = conversation
        let sourceChanged = conversation.destination.source != option.destination.source
        updated.destination = option.destination
        updated.modelName = option.name
        if sourceChanged { updated.serverThreadID = nil; updated.serverBacked = false }
        guard !conversation.serverBacked || !conversation.messages.isEmpty else { throw ReaderServiceError.busy }
        try update { state in
            let index = state.conversations.firstIndex { $0.id == conversation.id || $0.serverThreadID == conversation.id }
            guard conversation.pending == nil, index.flatMap({ state.conversations[$0].pending }) == nil else {
                throw ReaderServiceError.busy
            }
            if sourceChanged || !conversation.serverBacked {
                if let index {
                    updated.ownerScope = state.conversations[index].ownerScope ?? conversation.ownerScope
                    state.conversations[index] = updated
                } else {
                    state.conversations.append(updated)
                }
            } else if let index {
                state.conversations[index].destination = option.destination
                state.conversations[index].modelName = option.name
            }
        }
        return updated
    }

    func deleteConversation(_ id: String) throws {
        guard !active.contains(id) else { throw ReaderServiceError.busy }
        try update { state in
            guard state.conversations.first(where: { $0.id == id })?.pending?.jobID == nil else { throw ReaderServiceError.busy }
            state.conversations.removeAll { $0.id == id }
        }
    }

    private func conversation(_ id: String, content: ReadingContent, server: BookDockServer?) throws -> ReaderAIConversation {
        guard let value = try conversations(content: content, account: server?.account).first(where: { $0.id == id || $0.serverThreadID == id }) else {
            throw ReaderServiceError.unavailable
        }
        return value
    }

    @discardableResult
    private func changeConversation(_ id: String, _ edit: (inout ReaderAIConversation) throws -> Void) throws -> ReaderAIConversation {
        var updated: ReaderAIConversation?
        try update { state in
            guard let index = state.conversations.firstIndex(where: { $0.id == id || $0.serverThreadID == id }) else { throw ReaderServiceError.unavailable }
            try edit(&state.conversations[index])
            updated = state.conversations[index]
        }
        guard let updated else { throw ReaderServiceError.unavailable }
        return updated
    }

    func send(conversationID: String, content: ReadingContent, server: BookDockServer?, prompt: String,
              attachment: ReaderAIContext? = nil, command: ReaderAICommandChoice? = nil,
              readingScope: String = "to_here", enabledTools: [String] = ReaderAI.serverToolNames,
              assistantModeID: String? = nil, assistantModePrompt: String? = nil,
              onUpdate: (InstanceAIJob) -> Void = { _ in }) async throws -> ReaderAIConversation {
        guard active.insert(conversationID).inserted else { throw ReaderServiceError.busy }
        defer { active.remove(conversationID) }
        let conversation = try conversation(conversationID, content: content, server: server)
        guard conversation.pending == nil else { throw ReaderServiceError.busy }
        let context = try attachment ?? ReaderAIContext(selection: nil)
        var text = prompt.trimmingCharacters(in: .whitespacesAndNewlines)
        var instancePromptID: String?
        if let command {
            let definition: ReaderAICommand?
            switch command {
            case let .device(id):
                definition = try effectiveDeviceCommands().first { $0.id == id && $0.enabled }
            case let .instance(account, id):
                guard let server, server.account == account else { throw ReaderServiceError.unavailable }
                definition = try await server.aiStatus().prompts.first { $0.id == id && $0.enabled }
                guard server.account == account else { throw ReaderServiceError.unavailable }
                if conversation.destination.source == .instance { instancePromptID = id }
            }
            guard let definition else { throw ReaderServiceError.unavailable }
            text = definition.prompt
        }
        guard !text.isEmpty, text.utf16.count <= 50_000 else { throw ReaderServiceError.invalidInput }
        try Task.checkCancellation()
        let pending = ReaderAIPending(id: UUID().uuidString, message: ReaderAIMessage(role: .user, content: text, context: context),
                                      instancePromptID: instancePromptID, runID: nil, readingScope: readingScope,
                                      enabledTools: enabledTools, assistantModeID: assistantModeID,
                                      assistantModePrompt: assistantModePrompt)
        let updated = try changeConversation(conversationID) { $0.pending = pending }
        return try await perform(updated, content: content, server: server, onUpdate: onUpdate)
    }

    func resume(conversationID: String, content: ReadingContent, server: BookDockServer?,
                onUpdate: (InstanceAIJob) -> Void = { _ in }) async throws -> ReaderAIConversation {
        guard active.insert(conversationID).inserted else { throw ReaderServiceError.busy }
        defer { active.remove(conversationID) }
        let conversation = try conversation(conversationID, content: content, server: server)
        return try await perform(conversation, content: content, server: server, onUpdate: onUpdate)
    }

    func cancel(conversationID: String, content: ReadingContent, server: BookDockServer?) async throws {
        let conversation = try conversation(conversationID, content: content, server: server)
        guard let pending = conversation.pending else { return }
        var jobID = pending.jobID
        if conversation.destination.source == .device || (content.isDeviceAIContent && jobID == nil) {
            localRequests[conversation.id]?.cancel()
        } else if let server {
            if jobID == nil {
                guard !active.contains(conversationID) else { throw ReaderServiceError.busy }
                let jobs = try await server.aiJobs(content: content)
                jobID = jobs.first(where: { $0.clientRequestId == pending.id })?.id
            }
            if let jobID {
                do {
                    let job = try await server.cancelAIJob(jobID)
                    if job.state == .completed {
                        _ = try complete(conversationID, pending: pending, output: job.content, jobID: jobID,
                                         citations: job.citations, receipt: job.receipt)
                        try await acknowledge(jobID, conversation: conversation, server: server)
                        return
                    }
                } catch let error as ServerError where error.httpStatus == 404 {
                    // An expired or removed job no longer needs cancellation.
                }
            }
        } else if active.contains(conversationID) {
            throw ReaderServiceError.busy
        }
        try changeConversation(conversationID) {
            if $0.pending?.id == pending.id {
                $0.pending = nil
                $0.acknowledgement = jobID
            }
        }
        if let jobID, let server { try await acknowledge(jobID, conversation: conversation, server: server) }
    }

    private func performLocal(_ conversation: ReaderAIConversation, pending: ReaderAIPending,
                              content: ReadingContent, server: BookDockServer?,
                              onUpdate: (InstanceAIJob) -> Void) async throws -> ReaderAIConversation {
        let (updates, sink) = AsyncStream<InstanceAIJob>.makeStream(bufferingPolicy: .bufferingNewest(1))
        let request = Task { @MainActor in
            defer { sink.finish() }
            return try await self.localAnswer(conversation, pending: pending, content: content, server: server) {
                sink.yield($0)
            }
        }
        localRequests[conversation.id] = request
        defer { localRequests[conversation.id] = nil }
        let output = try await withTaskCancellationHandler {
            for await update in updates {
                try Task.checkCancellation()
                onUpdate(update)
            }
            return try await request.value
        } onCancel: {
            request.cancel()
        }
        try Task.checkCancellation()
        guard try self.conversation(conversation.id, content: content, server: server).pending?.id == pending.id else {
            throw CancellationError()
        }
        return try complete(conversation.id, pending: pending, output: output.content, jobID: nil,
                            citations: output.citations, receipt: output.receipt)
    }

    private func localAnswer(_ conversation: ReaderAIConversation, pending: ReaderAIPending,
                             content: ReadingContent, server: BookDockServer?,
                             update: (InstanceAIJob) -> Void) async throws -> LocalAnswer {
        guard conversation.scopeKey == content.readerAIKey,
              let url = Bundle.main.url(forResource: "native-ai", withExtension: "js"),
              let context = JSContext() else { throw ReaderServiceError.unavailable }
        let executor = executorScope == content.readerAIKey ? localBookToolExecutor : nil
        if executor == nil && pending.enabledTools.contains(where: Self.localToolNames.contains) {
            throw ReaderServiceError.unavailable
        }
        let end = pending.editMessageID.flatMap { id in conversation.messages.firstIndex { $0.id == id } }
            ?? (pending.regenerate == true ? conversation.messages.lastIndex { $0.role == .user } : nil)
            ?? conversation.messages.endIndex
        let history = conversation.messages[..<end].filter { $0.selected != false && $0.role != .system }
        let attachment = try pending.message.context ?? ReaderAIContext(selection: nil)
        var input: [String: Any] = [
            "prompt": pending.message.content, "readingScope": pending.readingScope,
            "enabledTools": pending.enabledTools.filter(Self.localToolNames.contains),
            "revisionId": content.revisionID,
            "history": history.map { ["role": $0.role.rawValue, "content": $0.content] },
            "context": try JSONSerialization.jsonObject(with: JSONEncoder().encode(attachment))
        ]
        input["assistantModePrompt"] = pending.assistantModePrompt
        let connection: DeviceAIConnection?
        switch conversation.destination {
        case let .instance(account, modelID, destinationID):
            guard server?.account == account else { throw CancellationError() }
            connection = nil
            input["modelId"] = modelID
            input["destinationId"] = destinationID
        case let .device(connectionID, destinationID, modelID, upstreamID):
            let state = try read()
            guard let found = state.connections.first(where: { $0.id == connectionID && $0.destination == destinationID }),
                  state.models.contains(where: { $0.id == modelID && $0.enabled && $0.upstreamID == upstreamID && $0.connectionID == connectionID }) else {
                throw ReaderServiceError.unavailable
            }
            connection = found
            input["modelId"] = upstreamID
            input["protocol"] = found.dialect == .openAI ? "openai-compatible" : found.dialect.rawValue
        }
        context.evaluateScript(try String(contentsOf: url, encoding: .utf8))
        let json = String(decoding: try JSONSerialization.data(withJSONObject: input), as: UTF8.self)
        guard let engine = context.objectForKeyedSubscript("BookDockAI")?.invokeMethod("start", withArguments: [json]),
              context.exception == nil, engine.isObject else { throw ReaderServiceError.invalidInput }
        func invoke(_ name: String, _ argument: String) throws -> String {
            guard let value = engine.invokeMethod(name, withArguments: [argument]), context.exception == nil,
                  value.isString, let result = value.toString() else { throw ReaderServiceError.invalidResponse }
            return result
        }
        var text = ""
        func emit(_ tool: InstanceAIToolEvent? = nil) {
            update(InstanceAIJob(id: pending.id, kind: "local", scopeKey: conversation.scopeKey,
                                 clientRequestId: pending.id, threadId: conversation.id, runId: nil,
                                 state: .running, content: text, citations: [], receipt: nil, tool: tool, error: nil))
        }
        func delta(_ value: String) {
            text += value
            emit()
        }
        var result = ""
        while true {
            try Task.checkCancellation()
            guard try self.conversation(conversation.id, content: content, server: server).pending?.id == pending.id else {
                throw CancellationError()
            }
            let action = try invoke("next", result)
            guard let step = try JSONSerialization.jsonObject(with: Data(action.utf8)) as? [String: Any] else {
                throw ReaderServiceError.invalidResponse
            }
            if let answer = step["answer"] {
                return try JSONDecoder().decode(LocalAnswer.self, from: JSONSerialization.data(withJSONObject: answer))
            }
            if let tool = step["tool"] as? [String: Any] {
                guard let executor, executorScope == content.readerAIKey, let name = tool["name"] as? String,
                      pending.enabledTools.contains(name), let raw = tool["arguments"] as? String,
                      let args = try JSONSerialization.jsonObject(with: Data((raw.isEmpty ? "{}" : raw).utf8)) as? [String: Any]
                else { throw ReaderServiceError.invalidResponse }
                emit(InstanceAIToolEvent(name: name, phase: "start", chapterIndex: args["chapterIndex"] as? Int, resultChars: nil))
                result = try await executor(name, args, pending.readingScope)
                emit(InstanceAIToolEvent(name: name, phase: "result", chapterIndex: args["chapterIndex"] as? Int, resultChars: result.utf16.count))
                continue
            }
            guard let body = step["body"] as? [String: Any] else { throw ReaderServiceError.invalidResponse }
            if let connection, case let .device(_, _, _, upstreamID) = conversation.destination {
                try await provider.stream(connection, model: upstreamID, body: body) { raw in
                    let chunk = try invoke("event", raw)
                    if !chunk.isEmpty { delta(chunk) }
                }
                result = try invoke("finish", "")
            } else if let server, case let .instance(account, _, _) = conversation.destination {
                result = try await server.localAITurn(body, account: account, delta: delta)
            } else { throw ReaderServiceError.unavailable }
        }
    }

    private func perform(_ conversation: ReaderAIConversation, content: ReadingContent, server: BookDockServer?,
                         onUpdate: (InstanceAIJob) -> Void = { _ in }) async throws -> ReaderAIConversation {
        if let acknowledgement = conversation.acknowledgement, let server {
            try await acknowledge(acknowledgement, conversation: conversation, server: server)
        }
        guard let pending = conversation.pending else {
            return try self.conversation(conversation.id, content: content, server: server)
        }
        if conversation.destination.source == .device || (content.isDeviceAIContent && pending.jobID == nil) {
            return try await performLocal(conversation, pending: pending, content: content, server: server, onUpdate: onUpdate)
        }
        guard case let .instance(account, _, _) = conversation.destination, let server,
              server.account == account else { throw ReaderServiceError.unavailable }
        var job: InstanceAIJob
        do {
            if let id = pending.jobID {
                job = try await server.aiJob(id)
            } else {
                job = try await server.createAIJob(conversation: conversation, pending: pending, content: content)
                let accepted = job
                try changeConversation(conversation.id) {
                    $0.pending?.jobID = accepted.id
                    $0.pending?.runID = accepted.runId
                    if accepted.kind == "book" { $0.serverThreadID = accepted.threadId }
                }
            }
        } catch let error as ServerError where error.httpStatus == 404 && pending.jobID != nil {
            try changeConversation(conversation.id) { if $0.pending?.id == pending.id { $0.pending = nil } }
            throw error
        }
        while true {
            guard server.account == account, job.clientRequestId == pending.id else { throw ReaderServiceError.invalidResponse }
            let latest = try self.conversation(conversation.id, content: content, server: server)
            guard latest.pending?.id == pending.id else { throw CancellationError() }
            onUpdate(job)
            if job.state != .running { break }
            try await Task.sleep(for: .milliseconds(700))
            job = try await server.aiJob(job.id)
        }
        if job.state == .completed {
            if case .server = content, let threadID = job.threadId,
               let detail = try? await server.aiThread(threadID, force: true) {
                guard server.account == account else { throw CancellationError() }
                let authoritative = ReaderAIConversation.fromServerThreadDetail(
                    detail, scopeKey: content.readerAIKey, account: account, modelName: conversation.modelName
                )
                try changeConversation(conversation.id) { local in
                    guard local.pending?.id == pending.id else { return }
                    local.serverThreadID = threadID
                    local.title = authoritative.title
                    local.updatedAt = authoritative.updatedAt
                    local.serverBacked = true
                    local.messages = []
                    local.pending = nil
                    local.acknowledgement = job.id
                }
                try await acknowledge(job.id, conversation: conversation, server: server)
                return authoritative
            }
            guard server.account == account else { throw CancellationError() }
            _ = try complete(conversation.id, pending: pending, output: job.content, jobID: job.id,
                             citations: job.citations, receipt: job.receipt)
        } else {
            try changeConversation(conversation.id) { $0.pending = nil; $0.acknowledgement = job.id }
        }
        try await acknowledge(job.id, conversation: conversation, server: server)
        if job.state != .completed {
            if let error = job.error { throw error }
            throw CancellationError()
        }
        return try self.conversation(conversation.id, content: content, server: server)
    }

    private func complete(_ id: String, pending: ReaderAIPending, output: String, jobID: String?,
                          citations: [InstanceAICitation] = [], receipt: InstanceAIReceipt? = nil) throws -> ReaderAIConversation {
        try changeConversation(id) { conversation in
            guard conversation.pending?.id == pending.id else { return }
            let existingUser = conversation.messages.last(where: { $0.role == .user })
            let groupID = (pending.regenerate == true ? existingUser?.revisionGroupId : nil) ?? UUID().uuidString
            if pending.regenerate == true {
                for index in conversation.messages.indices where conversation.messages[index].role == .assistant
                    && conversation.messages[index].revisionGroupId == groupID {
                    conversation.messages[index].selected = false
                }
            }
            let currentRevision = conversation.messages.filter { $0.revisionGroupId == groupID }.compactMap(\.revision).max() ?? 0
            guard let context = pending.message.context ?? existingUser?.context else { return }
            let retry = InstanceAIRetryRecipe(context: context,
                                              readingScope: pending.readingScope, enabledTools: pending.enabledTools,
                                              modelId: nil, assistantMode: nil, assistantModeId: pending.assistantModeID,
                                              assistantModePrompt: pending.assistantModePrompt)
            if pending.editMessageID != nil {
                if let index = conversation.messages.firstIndex(where: { $0.id == pending.editMessageID }) {
                    conversation.messages.removeSubrange(index...)
                }
            }
            if pending.regenerate != true {
                conversation.messages.append(ReaderAIMessage(id: pending.message.id ?? UUID().uuidString,
                                                             role: .user, revisionGroupId: groupID, revision: 1,
                                                             content: pending.message.content, context: pending.message.context,
                                                             retry: retry))
            }
            conversation.messages.append(ReaderAIMessage(id: UUID().uuidString, role: .assistant,
                                                         revisionGroupId: groupID, revision: currentRevision + 1,
                                                         content: output, citations: citations, receipt: receipt, selected: true))
            conversation.pending = nil
            conversation.acknowledgement = jobID
        }
    }

    private func acknowledge(_ jobID: String, conversation: ReaderAIConversation, server: BookDockServer) async throws {
        guard case let .instance(account, _, _) = conversation.destination, server.account == account else { return }
        do {
            try await server.acknowledgeAIJob(jobID)
        } catch let error as ServerError where error.httpStatus == 404 {
            // A completed job can age out while the device is offline.
        } catch {
            // The result is already on disk. Retry the acknowledgement when the conversation resumes.
            return
        }
        try changeConversation(conversation.id) {
            if $0.acknowledgement == jobID { $0.acknowledgement = nil }
        }
    }
}
