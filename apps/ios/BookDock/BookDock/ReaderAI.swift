import Foundation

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
}

struct ReaderAIOption: Identifiable {
    let destination: ReaderAIDestination
    let name: String
    let connectionName: String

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
    let destination: ReaderAIDestination
    var messages: [ReaderAIMessage] = []
    var serverThreadID: String?
    var pending: ReaderAIPending?
    var acknowledgement: String?
}

struct ReaderAIPending: Codable {
    let id: String
    let message: ReaderAIMessage
    let instancePromptID: String?
    var jobID: String?
}

extension ReadingContent {
    var readerAIKey: String { Self.hash([positionKey]) }
}

final class ReaderAI {
    private struct State: Codable {
        var connections: [DeviceAIConnection] = []
        var models: [DeviceAIModel] = []
        var commands: [ReaderAICommand] = []
        var commandsSeeded: Bool?
        var conversations: [ReaderAIConversation] = []
        var preferredSource: ReaderAIDestination.Source?
        var preferredDeviceModel: UUID?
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

    static let shared = ReaderAI(directory: .applicationSupportDirectory.appending(component: "BookDock"))

    private let file: URL
    private let provider = DeviceAIProvider()
    private var active = Set<String>()
    private var deviceRequests: [String: Task<String, Error>] = [:]

    init(directory: URL) {
        file = directory.appending(component: "reader-ai.json")
    }

    private func read() throws -> State {
        do {
            return try JSONDecoder().decode(State.self, from: Data(contentsOf: file))
        } catch let error as CocoaError where error.code == .fileReadNoSuchFile {
            return State()
        }
    }

    private func update(_ edit: (inout State) throws -> Void) throws {
        var state = try read()
        try edit(&state)
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        try JSONEncoder().encode(state).write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    func deviceConfiguration() throws -> (connections: [DeviceAIConnection], models: [DeviceAIModel], commands: [ReaderAICommand]) {
        let state = try read()
        return (state.connections, state.models, resolvedCommands(in: state))
    }

    func effectiveDeviceCommands() throws -> [ReaderAICommand] {
        resolvedCommands(in: try read())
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

    func deviceOptions() throws -> [ReaderAIOption] {
        let state = try read()
        return try state.models.compactMap { model in
            guard model.enabled, let connection = state.connections.first(where: { $0.id == model.connectionID }) else { return nil }
            if connection.dialect == .anthropic || connection.dialect == .gemini {
                guard try provider.hasCredential(for: connection) else { return nil }
            }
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

    func defaultOption(device: [ReaderAIOption], instance: [ReaderAIOption], lastInstanceModel: String?) throws -> ReaderAIOption? {
        let state = try read()
        let deviceDefault = device.first { option in
            if case let .device(_, _, id, _) = option.destination { return state.preferredDeviceModel == id }
            return false
        } ?? device.first
        let instanceDefault = instance.first { option in
            if case let .instance(_, id, _) = option.destination { return lastInstanceModel == id }
            return false
        } ?? instance.first
        if deviceDefault == nil || instanceDefault == nil { return deviceDefault ?? instanceDefault }
        switch state.preferredSource {
        case .device: return deviceDefault
        case .instance: return instanceDefault
        case nil: return nil
        }
    }

    func createConversation(content: ReadingContent, option: ReaderAIOption, explicitlySelected: Bool) throws -> ReaderAIConversation {
        let conversation = ReaderAIConversation(id: UUID().uuidString, scopeKey: content.readerAIKey, destination: option.destination)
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
        try read().conversations.filter { conversation in
            guard conversation.scopeKey == content.readerAIKey else { return false }
            if case let .instance(bound, _, _) = conversation.destination { return bound == account }
            return true
        }
    }

    func deleteConversation(_ id: String) throws {
        guard !active.contains(id) else { throw ReaderServiceError.busy }
        try update { state in
            guard state.conversations.first(where: { $0.id == id })?.pending?.jobID == nil else { throw ReaderServiceError.busy }
            state.conversations.removeAll { $0.id == id }
        }
    }

    private func conversation(_ id: String, content: ReadingContent, server: BookDockServer?) throws -> ReaderAIConversation {
        guard let value = try conversations(content: content, account: server?.account).first(where: { $0.id == id }) else {
            throw ReaderServiceError.unavailable
        }
        return value
    }

    @discardableResult
    private func changeConversation(_ id: String, _ edit: (inout ReaderAIConversation) -> Void) throws -> ReaderAIConversation {
        var updated: ReaderAIConversation?
        try update { state in
            guard let index = state.conversations.firstIndex(where: { $0.id == id }) else { throw ReaderServiceError.unavailable }
            edit(&state.conversations[index])
            updated = state.conversations[index]
        }
        guard let updated else { throw ReaderServiceError.unavailable }
        return updated
    }

    func send(conversationID: String, content: ReadingContent, server: BookDockServer?, prompt: String,
              attachment: ReaderAIContext? = nil, command: ReaderAICommandChoice? = nil,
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
            guard let definition, definition.scope != .selection || !context.selection.isEmpty else { throw ReaderServiceError.unavailable }
            text = definition.prompt
        }
        guard !text.isEmpty, text.utf16.count <= 50_000 else { throw ReaderServiceError.invalidInput }
        try Task.checkCancellation()
        let pending = ReaderAIPending(id: UUID().uuidString, message: ReaderAIMessage(role: .user, content: text, context: context),
                                      instancePromptID: instancePromptID)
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
        if conversation.destination.source == .device {
            deviceRequests[conversationID]?.cancel()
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
                        _ = try complete(conversationID, pending: pending, output: job.content, jobID: jobID)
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

    private func perform(_ conversation: ReaderAIConversation, content: ReadingContent, server: BookDockServer?,
                         onUpdate: (InstanceAIJob) -> Void) async throws -> ReaderAIConversation {
        if let acknowledgement = conversation.acknowledgement, let server {
            try await acknowledge(acknowledgement, conversation: conversation, server: server)
        }
        guard let pending = conversation.pending else {
            return try self.conversation(conversation.id, content: content, server: server)
        }
        switch conversation.destination {
        case let .device(connectionID, destinationID, modelID, upstreamID):
            let state = try read()
            guard let connection = state.connections.first(where: { $0.id == connectionID && $0.destination == destinationID }),
                  state.models.contains(where: { $0.id == modelID && $0.enabled && $0.upstreamID == upstreamID && $0.connectionID == connectionID }) else {
                throw ReaderServiceError.unavailable
            }
            let request = Task {
                try await provider.chat(conversation.messages + [pending.message], model: upstreamID, connection: connection)
            }
            deviceRequests[conversation.id] = request
            defer { deviceRequests[conversation.id] = nil }
            let output = try await withTaskCancellationHandler {
                try await request.value
            } onCancel: {
                request.cancel()
            }
            try Task.checkCancellation()
            guard try self.conversation(conversation.id, content: content, server: server).pending?.id == pending.id else {
                throw CancellationError()
            }
            return try complete(conversation.id, pending: pending, output: output, jobID: nil)
        case let .instance(account, _, _):
            guard let server, server.account == account else { throw ReaderServiceError.unavailable }
            var job: InstanceAIJob
            do {
                if let id = pending.jobID {
                    job = try await server.aiJob(id)
                } else {
                    job = try await server.createAIJob(conversation: conversation, pending: pending, content: content)
                    let accepted = job
                    try changeConversation(conversation.id) {
                        $0.pending?.jobID = accepted.id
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
                _ = try complete(conversation.id, pending: pending, output: job.content, jobID: job.id)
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
    }

    private func complete(_ id: String, pending: ReaderAIPending, output: String, jobID: String?) throws -> ReaderAIConversation {
        try changeConversation(id) { conversation in
            guard conversation.pending?.id == pending.id else { return }
            conversation.messages.append(pending.message)
            conversation.messages.append(ReaderAIMessage(role: .assistant, content: output))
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
