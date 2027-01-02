import Foundation

enum ReaderServiceError: Error, LocalizedError {
    case unavailable, invalidInput, invalidResponse, busy
    case provider(Int)
    case instance(code: String, message: String)

    var errorDescription: String? {
        switch self {
        case .unavailable:
            return bookDockText("AI 服务当前不可用，请重试。")
        case .invalidInput:
            return bookDockText("输入内容无效或超出长度限制。")
        case .invalidResponse:
            return bookDockText("AI 服务返回了无效响应。")
        case .busy:
            return bookDockText("当前对话正在处理中，请稍候。")
        case .provider(let status):
            return String(format: bookDockText("AI 服务返回错误（HTTP %lld）。"), status)
        case .instance(_, let message):
            return message.isEmpty ? bookDockText("AI 服务请求失败。") : message
        }
    }
}

struct ReaderServiceFailure: Codable, Error {
    let code: String
    let message: String
}

struct InstanceTranslationPreferences: Codable {
    struct Channel: Codable {
        var kind = "ai"
        var modelId: String?

        func encode(to encoder: Encoder) throws {
            enum Key: String, CodingKey { case kind, modelId }
            var container = encoder.container(keyedBy: Key.self)
            try container.encode(kind, forKey: .kind)
            try container.encode(modelId, forKey: .modelId)
        }
    }

    var targetLang: String
    var channel: Channel
}

struct InstanceTranslationUpdate {
    let selection: ReaderAnchor
    let text: String
}

struct InstanceSpeechConfiguration {
    enum Engine: String, Codable { case system, edge, service, deviceService }
    var engine: Engine
    var serviceID: String?
    var voiceID: String?
    var rate: Double
    var autoNext: Bool
}

struct InstanceSpeechServiceDraft: Encodable {
    let name: String
    let provider: String
    var baseUrl: URL?
    var model: String?
    var defaultVoice: String?
    var options: [String: InstanceSpeechService.Option]?
    var secrets: [String: String]?
}

struct InstanceSpeechService: Decodable, Identifiable {
    enum Option: Codable {
        case text(String), number(Double), flag(Bool)

        init(from decoder: Decoder) throws {
            let value = try decoder.singleValueContainer()
            if let text = try? value.decode(String.self) { self = .text(text) }
            else if let flag = try? value.decode(Bool.self) { self = .flag(flag) }
            else { self = .number(try value.decode(Double.self)) }
        }

        func encode(to encoder: Encoder) throws {
            var value = encoder.singleValueContainer()
            switch self {
            case .text(let text): try value.encode(text)
            case .number(let number): try value.encode(number)
            case .flag(let flag): try value.encode(flag)
            }
        }
    }

    let id: String
    let name: String
    let provider: String
    let baseUrl: String?
    let model: String?
    let defaultVoice: String?
    let options: [String: Option]
    let credentialsConfigured: Bool
    let enabled: Bool
    let order: Int
    let availability: String
    let mine: Bool
}

struct InstanceReaderServiceProvider: Decodable, Identifiable {
    let id: String
    let name: String?
    let kind: String?
    let defaultBaseUrl: String?
    let defaultModel: String?
    let requiresApiKey: Bool?
}

struct InstanceSpeechVoice: Decodable, Identifiable {
    let id: String
    let name: String
    let lang: String
}

struct InstanceTTSDeviceCredential: Decodable {
    let serviceId: String
    let provider: String
    let baseUrl: String?
    let model: String?
    let defaultVoice: String?
    let options: [String: InstanceSpeechService.Option]
    let secrets: [String: String]
}

struct InstanceSpeechAudio {
    struct Boundary: Decodable {
        let offset: Double
        let duration: Double
        let text: String
    }

    let data: Data
    let boundaries: [Boundary]
}

struct InstanceAIModel: Decodable, Identifiable {
    struct Capabilities: Decodable {
        let vision: Bool?
        let tools: Bool?
        let reasoning: Bool?
        let embedding: Bool?
    }

    let id: String
    let name: String
    let connectionId: String
    let connectionName: String
    let upstreamModelId: String
    let provider: String
    let destinationId: String?
    let enabled: Bool
    let mine: Bool
    let capabilities: Capabilities?
}

struct InstanceAIConnection: Decodable, Identifiable {
    let id: String
    let name: String
    let provider: String
    let baseUrl: String?
    let apiKeyConfigured: Bool
    let availability: String
    let mine: Bool
}

struct InstanceAIDeviceCredential: Decodable {
    let connectionId: String
    let provider: String
    let baseUrl: String?
    let apiKey: String?
}

struct InstanceAIStatus: Decodable {
    private enum CodingKeys: String, CodingKey { case models, prompts, lastUsedModelId, modes, lastUsedConversationSettings }

    let models: [InstanceAIModel]
    let prompts: [ReaderAICommand]
    let lastUsedModelId: String?
    let modes: [InstanceAIMode]
    let lastUsedConversationSettings: InstanceAIConversationSettings

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        models = try container.decode([InstanceAIModel].self, forKey: .models)
        prompts = try container.decode([ReaderAICommand].self, forKey: .prompts)
        lastUsedModelId = try container.decodeIfPresent(String.self, forKey: .lastUsedModelId)
        modes = try container.decodeIfPresent([InstanceAIMode].self, forKey: .modes) ?? []
        lastUsedConversationSettings = try container.decodeIfPresent(InstanceAIConversationSettings.self, forKey: .lastUsedConversationSettings) ?? .default
    }
}

struct InstanceAIConfiguration: Decodable {
    private enum CodingKeys: String, CodingKey { case connections, models, prompts, modes, lastUsedConversationSettings }

    let connections: [InstanceAIConnection]
    let models: [InstanceAIModel]
    let prompts: [ReaderAICommand]
    let modes: [InstanceAIMode]
    let lastUsedConversationSettings: InstanceAIConversationSettings

    init(connections: [InstanceAIConnection], models: [InstanceAIModel], prompts: [ReaderAICommand],
         modes: [InstanceAIMode] = [], lastUsedConversationSettings: InstanceAIConversationSettings = .default) {
        self.connections = connections
        self.models = models
        self.prompts = prompts
        self.modes = modes
        self.lastUsedConversationSettings = lastUsedConversationSettings
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        connections = try container.decode([InstanceAIConnection].self, forKey: .connections)
        models = try container.decode([InstanceAIModel].self, forKey: .models)
        prompts = try container.decode([ReaderAICommand].self, forKey: .prompts)
        modes = try container.decodeIfPresent([InstanceAIMode].self, forKey: .modes) ?? []
        lastUsedConversationSettings = try container.decodeIfPresent(InstanceAIConversationSettings.self, forKey: .lastUsedConversationSettings) ?? .default
    }
}

struct InstanceAIMode: Codable, Identifiable {
    let id: String
    let name: String
    let prompt: String
    let builtIn: Bool
}

struct InstanceAIConversationSettings: Codable {
    private enum CodingKeys: String, CodingKey { case readingScope, enabledTools, assistantModeId, destinationId }

    let readingScope: String
    let enabledTools: [String]
    let assistantModeId: String
    let destinationID: String?

    static let `default` = InstanceAIConversationSettings(
        readingScope: "to_here",
        enabledTools: ReaderAI.serverToolNames,
        assistantModeId: "assistant"
    )

    init(readingScope: String, enabledTools: [String], assistantModeId: String, destinationID: String? = nil) {
        self.readingScope = readingScope == "full_book" ? "full_book" : "to_here"
        self.enabledTools = enabledTools.reduce(into: [String]()) { result, tool in
            guard ReaderAI.serverToolNames.contains(tool), !result.contains(tool) else { return }
            result.append(tool)
        }
        self.assistantModeId = assistantModeId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "assistant" : assistantModeId
        self.destinationID = destinationID
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        let scope = try container.decodeIfPresent(String.self, forKey: .readingScope) ?? "to_here"
        let tools = try container.decodeIfPresent([String].self, forKey: .enabledTools) ?? ReaderAI.serverToolNames
        let mode = try container.decodeIfPresent(String.self, forKey: .assistantModeId) ?? "assistant"
        readingScope = scope == "full_book" ? "full_book" : "to_here"
        enabledTools = tools.reduce(into: [String]()) { result, tool in
            guard ReaderAI.serverToolNames.contains(tool), !result.contains(tool) else { return }
            result.append(tool)
        }
        assistantModeId = mode.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "assistant" : mode
        destinationID = try container.decodeIfPresent(String.self, forKey: .destinationId)
    }

    func encode(to encoder: Encoder) throws {
        var container = encoder.container(keyedBy: CodingKeys.self)
        try container.encode(readingScope, forKey: .readingScope)
        try container.encode(enabledTools, forKey: .enabledTools)
        try container.encode(assistantModeId, forKey: .assistantModeId)
        try container.encodeIfPresent(destinationID, forKey: .destinationId)
    }
}

struct InstanceAIThread: Decodable, Identifiable {
    struct Settings: Decodable {
        let readingScope: String
        let enabledTools: [String]
        let assistantModeId: String?
        let modelId: String?
        let destinationId: String?
    }
    let id: String
    let bookId: String
    let title: String
    let createdAt: Int
    let updatedAt: Int
    let messageCount: Int
    let settings: Settings
}

struct InstanceAIThreadDetail: Decodable, Identifiable {
    let id: String
    let bookId: String
    let title: String
    let createdAt: Int
    let updatedAt: Int
    let messageCount: Int
    let settings: InstanceAIThread.Settings
    let messages: [InstanceAIMessage]
    let generation: InstanceAIGenerationRun?
}

struct InstanceAIRetryRecipe: Codable {
    let context: ReaderAIContext
    let readingScope: String
    let enabledTools: [String]
    let modelId: String?
    let assistantMode: String?
    let assistantModeId: String?
    let assistantModePrompt: String?
}

struct InstanceAINormalizedEvent: Codable {
    let type: String
    let name: String?
    let phase: String?
    let chapterIndex: Int?
    let resultChars: Int?
    let citationId: String?
}

struct InstanceAIMessageEvent: Codable, Identifiable {
    let id: String
    let sequence: Int
    let event: InstanceAINormalizedEvent
    let createdAt: Int
}

struct InstanceAIMessage: Decodable, Identifiable {
    let id: String
    let threadId: String
    let role: String
    let revisionGroupId: String?
    let revision: Int
    let content: String
    let context: InstanceAIReceipt?
    let retry: InstanceAIRetryRecipe?
    let citations: [InstanceAICitation]
    let events: [InstanceAIMessageEvent]
    let createdAt: Int
    let aborted: Bool
}

struct InstanceAIMessageRevision: Decodable, Identifiable {
    let id: String
    let revisionGroupId: String
    let revision: Int
    let content: String
    let citations: [InstanceAICitation]
    let events: [InstanceAIMessageEvent]
    let createdAt: Int
    let aborted: Bool
    let selected: Bool
}

struct InstanceAIGenerationRun: Decodable, Identifiable {
    let id: String
    let requestId: String
    let threadId: String
    let targetMessageId: String?
    let state: String
    let stateRevision: Int
    let checkpointSeq: Int
    let checkpointText: String
    let errorCode: String?
    let reason: String?
    let createdAt: Int
    let updatedAt: Int
    let terminalAt: Int?
}

struct InstanceAIModelTest: Decodable {
    let ok: Bool
    let provider: String
    let upstreamModelId: String
    let latencyMs: Int
}

struct InstanceAIJob: Decodable, Identifiable {
    enum State: String, Decodable { case running, completed, failed, cancelled, interrupted }

    let id: String
    let kind: String
    let scopeKey: String
    let clientRequestId: String
    let threadId: String?
    let runId: String?
    let state: State
    let content: String
    let citations: [InstanceAICitation]
    let receipt: InstanceAIReceipt?
    let tool: InstanceAIToolEvent?
    let error: ReaderServiceFailure?
}

struct InstanceAICitation: Codable, Identifiable {
    let id: String
    let chapterIndex: Int
    let chapterId: String
    let chapterTitle: String
    let startOffset: Int
    let endOffset: Int
    let excerpt: String
    var sourceType: String? = nil
    var sourceCfi: String? = nil
    var quote: String? = nil
    var textBasis: String? = nil
    var chapterHref: String? = nil
    var visibleTextVersion: String? = nil
    var revisionId: String? = nil
}

struct InstanceAIReceipt: Codable {
    let questionChars: Int?
    let selectionChars: Int
    let beforeChars: Int
    let paragraphChars: Int?
    let chapterChars: Int?
    let directChapterChars: Int?
    let directChapterReferences: [DirectChapterReference]?
    let ragChars: Int?
    let notesChars: Int?
    let contextChars: Int
    let chapterTitle: String?
    let sourceCfi: String
    let readingScope: String?
    let enabledTools: [String]?
    let model: String?

    struct DirectChapterReference: Codable {
        let chapterIndex: Int
        let chapterTitle: String?
    }
}

struct InstanceAIToolEvent: Codable {
    let name: String
    let phase: String
    let chapterIndex: Int?
    let resultChars: Int?
}

struct ReaderAICommand: Codable, Identifiable {
    enum Scope: String, Codable { case selection, reading, both }

    var id = UUID().uuidString
    var name: String
    var prompt: String
    var scope: Scope
    var enabled = true
    var mine: Bool?
    var order: Int?
    var builtIn: Bool?
    var availability: String?
}

struct ReaderAIContext: Codable {
    struct ChapterReference: Codable {
        let chapterIndex: Int
        let chapterTitle: String?
        let text: String
        var chapterHref: String?
    }

    let chapterIndex: Int
    let chapterTitle: String?
    let chapterHref: String?
    let cfiRange: String
    let selection: String
    let paragraph: String?
    let chapterReferences: [ChapterReference]?

    init(selection: ReaderAnchor?, paragraph: String? = nil, chapter: ChapterReference? = nil,
         chapterIndex: Int = -1, chapterHref: String? = nil) throws {
        try self.init(selection: selection, paragraph: paragraph,
                      chapters: chapter.map { [$0] } ?? [],
                      chapterIndex: chapterIndex, chapterHref: chapterHref)
    }

    init(selection: ReaderAnchor?, paragraph: String? = nil, chapters: [ChapterReference],
         chapterIndex: Int = -1, chapterHref: String? = nil) throws {
        let text = selection?.text?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let trimmedParagraph = paragraph?.trimmingCharacters(in: .whitespacesAndNewlines)
        let normalizedChapters = chapters.compactMap { chapter -> ChapterReference? in
            let chapterText = chapter.text.trimmingCharacters(in: .whitespacesAndNewlines)
            guard chapter.chapterIndex >= 0, !chapterText.isEmpty else { return nil }
            let href = chapter.chapterHref.flatMap { $0.utf16.count <= 2_000 ? $0 : nil }
            return ChapterReference(
                chapterIndex: chapter.chapterIndex,
                chapterTitle: chapter.chapterTitle.map { String($0.prefix(240)) },
                text: chapterText,
                chapterHref: href
            )
        }
        let chapterCharCount = normalizedChapters.reduce(0) { $0 + $1.text.utf16.count }
        let index = normalizedChapters.first?.chapterIndex ?? chapterIndex
        guard text.utf16.count + (trimmedParagraph?.utf16.count ?? 0) + chapterCharCount <= 100_000,
              (trimmedParagraph?.utf16.count ?? 0) <= 8_000, (-1...1_000_000).contains(index),
              chapters.count == normalizedChapters.count,
              selection == nil || ((selection?.cfi.utf16.count ?? 0) <= 2000 && !text.isEmpty) else {
            throw ReaderServiceError.invalidInput
        }
        self.chapterIndex = index
        chapterTitle = (selection?.chapter ?? normalizedChapters.first?.chapterTitle).map { String($0.prefix(240)) }
        let href = (chapterHref ?? selection?.spineHref ?? normalizedChapters.first?.chapterHref).flatMap { $0.utf16.count <= 2_000 ? $0 : nil }
        self.chapterHref = href
        cfiRange = selection?.cfi ?? "none"
        self.selection = text
        self.paragraph = trimmedParagraph
        chapterReferences = normalizedChapters.isEmpty ? nil : normalizedChapters
    }

    func withChapterReferences(_ references: [ChapterReference]) -> ReaderAIContext {
        ReaderAIContext(
            chapterIndex: chapterIndex,
            chapterTitle: chapterTitle,
            chapterHref: chapterHref,
            cfiRange: cfiRange,
            selection: selection,
            paragraph: paragraph,
            chapterReferences: references.isEmpty ? nil : references
        )
    }

    private init(chapterIndex: Int, chapterTitle: String?, chapterHref: String?, cfiRange: String,
                 selection: String, paragraph: String?, chapterReferences: [ChapterReference]?) {
        self.chapterIndex = chapterIndex
        self.chapterTitle = chapterTitle
        self.chapterHref = chapterHref
        self.cfiRange = cfiRange
        self.selection = selection
        self.paragraph = paragraph
        self.chapterReferences = chapterReferences
    }
}

struct ReaderAIMessage: Codable {
    enum Role: String, Codable { case system, user, assistant }

    private enum CodingKeys: String, CodingKey {
        case id, role, revisionGroupId, revision, content, context, citations, receipt, events, retry, aborted, selected
    }

    var id: String? = nil
    let role: Role
    var revisionGroupId: String? = nil
    var revision: Int? = nil
    let content: String
    var context: ReaderAIContext? = nil
    var citations: [InstanceAICitation] = []
    var receipt: InstanceAIReceipt? = nil
    var events: [InstanceAIMessageEvent] = []
    var retry: InstanceAIRetryRecipe? = nil
    var aborted: Bool = false
    var selected: Bool? = nil

    init(id: String? = nil, role: Role, revisionGroupId: String? = nil, revision: Int? = nil,
         content: String, context: ReaderAIContext? = nil, citations: [InstanceAICitation] = [],
         receipt: InstanceAIReceipt? = nil, events: [InstanceAIMessageEvent] = [],
         retry: InstanceAIRetryRecipe? = nil, aborted: Bool = false, selected: Bool? = nil) {
        self.id = id
        self.role = role
        self.revisionGroupId = revisionGroupId
        self.revision = revision
        self.content = content
        self.context = context
        self.citations = citations
        self.receipt = receipt
        self.events = events
        self.retry = retry
        self.aborted = aborted
        self.selected = selected
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decodeIfPresent(String.self, forKey: .id)
        role = try c.decode(Role.self, forKey: .role)
        revisionGroupId = try c.decodeIfPresent(String.self, forKey: .revisionGroupId)
        revision = try c.decodeIfPresent(Int.self, forKey: .revision)
        content = try c.decode(String.self, forKey: .content)
        context = try c.decodeIfPresent(ReaderAIContext.self, forKey: .context)
        citations = try c.decodeIfPresent([InstanceAICitation].self, forKey: .citations) ?? []
        receipt = try c.decodeIfPresent(InstanceAIReceipt.self, forKey: .receipt)
        events = try c.decodeIfPresent([InstanceAIMessageEvent].self, forKey: .events) ?? []
        retry = try c.decodeIfPresent(InstanceAIRetryRecipe.self, forKey: .retry)
        aborted = try c.decodeIfPresent(Bool.self, forKey: .aborted) ?? false
        selected = try c.decodeIfPresent(Bool.self, forKey: .selected)
    }
}
