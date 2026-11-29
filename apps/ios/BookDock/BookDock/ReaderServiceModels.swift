import Foundation

enum ReaderServiceError: Error {
    case unavailable, invalidInput, invalidResponse, busy
    case provider(Int)
    case instance(code: String, message: String)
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
    enum Engine: String, Codable { case system, edge, service }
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

struct InstanceAIStatus: Decodable {
    let models: [InstanceAIModel]
    let prompts: [ReaderAICommand]
    let lastUsedModelId: String?
}

struct InstanceAIConfiguration: Decodable {
    let connections: [InstanceAIConnection]
    let models: [InstanceAIModel]
    let prompts: [ReaderAICommand]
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
    let state: State
    let content: String
    let error: ReaderServiceFailure?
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
        let text = selection?.text?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let index = chapter?.chapterIndex ?? chapterIndex
        let paragraph = paragraph?.trimmingCharacters(in: .whitespacesAndNewlines)
        let chapterText = chapter?.text.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard text.utf16.count + (paragraph?.utf16.count ?? 0) + chapterText.utf16.count <= 100_000,
              (paragraph?.utf16.count ?? 0) <= 8_000, (-1...1_000_000).contains(index),
              chapter == nil || (index >= 0 && !chapterText.isEmpty),
              selection == nil || ((selection?.cfi.utf16.count ?? 0) <= 2000 && !text.isEmpty) else {
            throw ReaderServiceError.invalidInput
        }
        self.chapterIndex = index
        chapterTitle = (selection?.chapter ?? chapter?.chapterTitle).map { String($0.prefix(240)) }
        let href = (chapterHref ?? selection?.spineHref).flatMap { $0.utf16.count <= 2_000 ? $0 : nil }
        self.chapterHref = href
        cfiRange = selection?.cfi ?? "none"
        self.selection = text
        self.paragraph = paragraph
        chapterReferences = chapter.map {
            [ChapterReference(chapterIndex: $0.chapterIndex, chapterTitle: $0.chapterTitle.map { String($0.prefix(240)) },
                              text: chapterText, chapterHref: href)]
        }
    }
}

struct ReaderAIMessage: Codable {
    enum Role: String, Codable { case user, assistant }

    let role: Role
    let content: String
    var context: ReaderAIContext? = nil
}
