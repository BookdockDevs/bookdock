import CryptoKit
import Foundation
import Security

struct TTSProviderPreset: Identifiable, Hashable {
    let id: String
    let name: String
    let defaultBaseURL: String?
    let defaultModel: String?
    let defaultVoicePlaceholder: String

    static let catalog: [TTSProviderPreset] = [
        TTSProviderPreset(
            id: "openai",
            name: "OpenAI",
            defaultBaseURL: "https://api.openai.com/v1",
            defaultModel: nil,
            defaultVoicePlaceholder: "alloy"
        ),
        TTSProviderPreset(
            id: "azure",
            name: "Azure OpenAI / Speech",
            defaultBaseURL: nil,
            defaultModel: nil,
            defaultVoicePlaceholder: "zh-CN-XiaoxiaoNeural"
        ),
        TTSProviderPreset(
            id: "aliyun",
            name: "阿里云智能语音",
            defaultBaseURL: "https://nls-gateway.aliyuncs.com/stream/v1/tts",
            defaultModel: nil,
            defaultVoicePlaceholder: "xiaoyun"
        ),
        TTSProviderPreset(
            id: "dashscope",
            name: "通义千问 TTS",
            defaultBaseURL: "https://dashscope.aliyuncs.com",
            defaultModel: "qwen3-tts-instruct-flash",
            defaultVoicePlaceholder: "Cherry"
        ),
        TTSProviderPreset(
            id: "minimax",
            name: "MiniMax",
            defaultBaseURL: "https://api.minimaxi.com",
            defaultModel: "speech-2.8-turbo",
            defaultVoicePlaceholder: "Chinese (Mandarin)_Male_Announcer"
        ),
        TTSProviderPreset(
            id: "mimo",
            name: "MiMo",
            defaultBaseURL: "https://api.xiaomimimo.com/v1",
            defaultModel: "mimo-v2.5-tts",
            defaultVoicePlaceholder: "冰糖"
        ),
        TTSProviderPreset(
            id: "volcengine",
            name: "火山引擎",
            defaultBaseURL: "https://openspeech.bytedance.com/api/v3/tts/unidirectional",
            defaultModel: "seed-tts-2.0",
            defaultVoicePlaceholder: "zh_male_ruyaqingnian_uranus_bigtts"
        ),
    ]

    static func canonicalProvider(_ raw: String) -> String {
        raw == "openai-compatible" ? "openai" : raw
    }

    static func preset(for id: String) -> TTSProviderPreset? {
        let canonical = canonicalProvider(id)
        return catalog.first { $0.id == canonical }
    }

    static func displayName(for id: String) -> String {
        preset(for: id)?.name ?? id
    }

    static func requiredSecretKeys(for provider: String) -> [String] {
        canonicalProvider(provider) == "aliyun" ? ["appKey", "accessKeyId", "accessKeySecret"] : ["apiKey"]
    }

    static func requiresModel(for provider: String) -> Bool {
        let canonical = canonicalProvider(provider)
        return canonical != "aliyun" && canonical != "azure"
    }

    static func staticVoices(for provider: String) -> [InstanceSpeechVoice] {
        switch canonicalProvider(provider) {
        case "dashscope":
            return [
                InstanceSpeechVoice(id: "Cherry", name: "Cherry", lang: "zh-CN"),
                InstanceSpeechVoice(id: "Ethan", name: "Ethan", lang: "en-US"),
                InstanceSpeechVoice(id: "Serena", name: "Serena", lang: "en-US"),
                InstanceSpeechVoice(id: "Moon", name: "Moon", lang: "zh-CN"),
                InstanceSpeechVoice(id: "Eldric Sage", name: "Eldric Sage", lang: "en-US"),
            ]
        case "mimo":
            return [
                InstanceSpeechVoice(id: "冰糖", name: "冰糖", lang: "zh-CN"),
                InstanceSpeechVoice(id: "苏打", name: "苏打", lang: "zh-CN"),
                InstanceSpeechVoice(id: "茉莉", name: "茉莉", lang: "zh-CN"),
                InstanceSpeechVoice(id: "小宇", name: "小宇", lang: "zh-CN"),
            ]
        case "volcengine":
            return [
                InstanceSpeechVoice(id: "zh_male_ruyaqingnian_uranus_bigtts", name: "儒雅青年", lang: "zh-CN"),
                InstanceSpeechVoice(id: "zh_male_linjiananhai_uranus_bigtts", name: "邻家男孩", lang: "zh-CN"),
                InstanceSpeechVoice(id: "zh_male_huolixiaoge_uranus_bigtts", name: "活力小哥", lang: "zh-CN"),
                InstanceSpeechVoice(id: "zh_female_meilinvyou_uranus_bigtts", name: "美丽女友", lang: "zh-CN"),
            ]
        case "aliyun":
            return [
                InstanceSpeechVoice(id: "xiaoyun", name: "小云", lang: "zh-CN"),
                InstanceSpeechVoice(id: "xiaogang", name: "小刚", lang: "zh-CN"),
                InstanceSpeechVoice(id: "ruoxi", name: "若兮", lang: "zh-CN"),
                InstanceSpeechVoice(id: "siqi", name: "思琪", lang: "zh-CN"),
                InstanceSpeechVoice(id: "sijia", name: "思佳", lang: "zh-CN"),
            ]
        default:
            return [
                InstanceSpeechVoice(id: "alloy", name: "Alloy", lang: "en-US"),
                InstanceSpeechVoice(id: "ash", name: "Ash", lang: "en-US"),
                InstanceSpeechVoice(id: "coral", name: "Coral", lang: "en-US"),
                InstanceSpeechVoice(id: "echo", name: "Echo", lang: "en-US"),
                InstanceSpeechVoice(id: "fable", name: "Fable", lang: "en-US"),
                InstanceSpeechVoice(id: "nova", name: "Nova", lang: "en-US"),
                InstanceSpeechVoice(id: "onyx", name: "Onyx", lang: "en-US"),
                InstanceSpeechVoice(id: "sage", name: "Sage", lang: "en-US"),
                InstanceSpeechVoice(id: "shimmer", name: "Shimmer", lang: "en-US"),
            ]
        }
    }
}

extension InstanceSpeechService.Option {
    var stringValue: String? {
        switch self {
        case .text(let value): return value
        case .number(let value): return String(value)
        case .flag(let value): return value ? "true" : "false"
        }
    }

    var jsonValue: Any {
        switch self {
        case .text(let value): return value
        case .number(let value): return value
        case .flag(let value): return value
        }
    }
}

struct DeviceTTSService: Codable, Identifiable, Equatable {
    var id = UUID()
    var name: String
    var provider: String
    var baseUrl: String?
    var model: String?
    var defaultVoice: String?
    var options: [String: InstanceSpeechService.Option] = [:]
    var enabled: Bool = true
    var remoteID: String? = nil
    var accountScope: String? = nil

    var canonicalProvider: String {
        TTSProviderPreset.canonicalProvider(provider)
    }

    var destination: String {
        let region = options["region"]?.stringValue ?? ""
        return ReadingContent.hash([remoteID ?? id.uuidString, canonicalProvider, baseUrl ?? "", region])
    }

    static func == (lhs: DeviceTTSService, rhs: DeviceTTSService) -> Bool {
        lhs.id == rhs.id
            && lhs.name == rhs.name
            && lhs.provider == rhs.provider
            && lhs.baseUrl == rhs.baseUrl
            && lhs.model == rhs.model
            && lhs.defaultVoice == rhs.defaultVoice
            && lhs.enabled == rhs.enabled
            && lhs.remoteID == rhs.remoteID
            && lhs.accountScope == rhs.accountScope
            && lhs.options.mapValues(\.stringValue) == rhs.options.mapValues(\.stringValue)
    }

    func validate(secrets: [String: String]?, requireSecrets: Bool) throws {
        guard !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw DeviceTTSError.invalidConfiguration(bookDockText("请输入朗读服务名称。"))
        }
        let canonical = canonicalProvider
        if let base = baseUrl?.trimmingCharacters(in: .whitespacesAndNewlines), !base.isEmpty {
            guard let url = URL(string: base),
                  let components = URLComponents(url: url, resolvingAgainstBaseURL: false),
                  let host = components.host, !host.isEmpty,
                  components.user == nil, components.password == nil,
                  components.scheme == "https" || components.scheme == "http" else {
                throw DeviceTTSError.invalidConfiguration(bookDockText("接口地址格式无效。"))
            }
        }
        if canonical == "azure" {
            let region = options["region"]?.stringValue?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            guard !region.isEmpty else {
                throw DeviceTTSError.invalidConfiguration(bookDockText("Azure 朗读服务需要填写 Region。"))
            }
        }
        if TTSProviderPreset.requiresModel(for: canonical) {
            let trimmedModel = model?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            guard !trimmedModel.isEmpty else {
                throw DeviceTTSError.invalidConfiguration(bookDockText("请填写模型名称。"))
            }
        }
        if requireSecrets {
            let provided = secrets ?? [:]
            let required = TTSProviderPreset.requiredSecretKeys(for: canonical)
            for key in required {
                guard let value = provided[key]?.trimmingCharacters(in: .whitespacesAndNewlines), !value.isEmpty else {
                    throw DeviceTTSError.invalidConfiguration(bookDockText("请填写完整的服务密钥。"))
                }
            }
        }
    }
}

enum DeviceTTSError: LocalizedError {
    case invalidConfiguration(String)
    case missingCredentials
    case providerFailed(String)
    case invalidAudio

    var errorDescription: String? {
        switch self {
        case .invalidConfiguration(let message): return message
        case .missingCredentials: return bookDockText("朗读服务密钥未配置或已失效。")
        case .providerFailed(let message): return message
        case .invalidAudio: return bookDockText("朗读服务未返回有效音频。")
        }
    }
}

final class DeviceTTSProvider {
    private struct CredentialEnvelope: Codable {
        let destination: String
        let secrets: [String: String]
    }

    private final class RedirectGuard: NSObject, URLSessionTaskDelegate {
        nonisolated func urlSession(
            _ session: URLSession,
            task: URLSessionTask,
            willPerformHTTPRedirection response: HTTPURLResponse,
            newRequest request: URLRequest,
            completionHandler: @escaping @Sendable (URLRequest?) -> Void
        ) {
            completionHandler(nil)
        }
    }

    private static let maxAudioBytes = 10 * 1024 * 1024
    private static let edgeAPIToken = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
    private static let edgeSpeechURL = "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1"
    private static let edgeChromiumVersion = "143.0.3650.75"
    private static let edgeChromiumMajorVersion = "143"
    private static let edgeGECEpochOffsetSeconds: Double = 11_644_473_600
    private static let edgeGECSalt = "Copyright (C) Microsoft Corporation. All rights reserved."

    private let session: URLSession

    init() {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpShouldSetCookies = false
        configuration.httpCookieStorage = nil
        configuration.urlCredentialStorage = nil
        configuration.timeoutIntervalForRequest = 30
        configuration.timeoutIntervalForResource = 45
        session = URLSession(configuration: configuration, delegate: RedirectGuard(), delegateQueue: nil)
    }

    // MARK: - Keychain

    private func credentialQuery(_ id: UUID) -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "BookDock.device-tts",
            kSecAttrAccount as String: id.uuidString,
        ]
    }

    func hasCredentials(for service: DeviceTTSService) -> Bool {
        guard let secrets = try? loadSecrets(for: service) else { return false }
        return TTSProviderPreset.requiredSecretKeys(for: service.canonicalProvider).allSatisfy { key in
            !(secrets[key]?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ?? true)
        }
    }

    func loadSecrets(for service: DeviceTTSService) throws -> [String: String] {
        var query = credentialQuery(service.id)
        query[kSecReturnData as String] = true
        var result: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        if status == errSecItemNotFound { return [:] }
        guard status == errSecSuccess, let data = result as? Data else {
            throw NSError(domain: NSOSStatusErrorDomain, code: Int(status))
        }
        let envelope = try JSONDecoder().decode(CredentialEnvelope.self, from: data)
        guard envelope.destination == service.destination else {
            throw DeviceTTSError.missingCredentials
        }
        return envelope.secrets
    }

    func saveSecrets(_ secrets: [String: String], for service: DeviceTTSService) throws {
        let filtered = secrets.reduce(into: [String: String]()) { partial, entry in
            let trimmed = entry.value.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty { partial[entry.key] = trimmed }
        }
        let query = credentialQuery(service.id)
        if filtered.isEmpty {
            let status = SecItemDelete(query as CFDictionary)
            guard status == errSecSuccess || status == errSecItemNotFound else {
                throw NSError(domain: NSOSStatusErrorDomain, code: Int(status))
            }
            return
        }
        let value = try JSONEncoder().encode(CredentialEnvelope(destination: service.destination, secrets: filtered))
        let update = [kSecValueData as String: value]
        var status = SecItemUpdate(query as CFDictionary, update as CFDictionary)
        if status == errSecItemNotFound {
            var insert = query.merging(update) { _, new in new }
            insert[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
            status = SecItemAdd(insert as CFDictionary, nil)
        }
        guard status == errSecSuccess else {
            throw NSError(domain: NSOSStatusErrorDomain, code: Int(status))
        }
    }

    func deleteSecrets(for id: UUID) throws {
        let query = credentialQuery(id)
        let status = SecItemDelete(query as CFDictionary)
        guard status == errSecSuccess || status == errSecItemNotFound else {
            throw NSError(domain: NSOSStatusErrorDomain, code: Int(status))
        }
    }

    // MARK: - Voices

    func listVoices(for service: DeviceTTSService, secrets: [String: String]) async throws -> [InstanceSpeechVoice] {
        switch service.canonicalProvider {
        case "azure":
            return try await listAzureVoices(service: service, secrets: secrets)
        case "minimax":
            return try await listMinimaxVoices(service: service, secrets: secrets)
        default:
            return TTSProviderPreset.staticVoices(for: service.canonicalProvider)
        }
    }

    private func listAzureVoices(service: DeviceTTSService, secrets: [String: String]) async throws -> [InstanceSpeechVoice] {
        let region = service.options["region"]?.stringValue?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard !region.isEmpty, let apiKey = secrets["apiKey"], !apiKey.isEmpty else { return [] }
        let urlString: String
        if let base = service.baseUrl?.trimmingCharacters(in: .whitespacesAndNewlines), !base.isEmpty {
            urlString = base.replacingOccurrences(of: "/cognitiveservices/v1", with: "/cognitiveservices/voices/list", options: [.caseInsensitive, .anchored, .backwards])
        } else {
            urlString = "https://\(region).tts.speech.microsoft.com/cognitiveservices/voices/list"
        }
        guard let url = URL(string: urlString) else { throw DeviceTTSError.invalidConfiguration(bookDockText("接口地址格式无效。")) }
        var request = URLRequest(url: url)
        request.setValue(apiKey, forHTTPHeaderField: "Ocp-Apim-Subscription-Key")
        let (data, response) = try await session.data(for: request)
        try ensureSuccess(response, providerName: "Azure")
        struct AzureVoice: Decodable {
            let ShortName: String?
            let LocalName: String?
            let Name: String?
            let Locale: String?
        }
        let decoded = try JSONDecoder().decode([AzureVoice].self, from: data)
        return decoded.compactMap { voice in
            guard let id = voice.ShortName, !id.isEmpty else { return nil }
            return InstanceSpeechVoice(id: id, name: voice.LocalName ?? voice.Name ?? id, lang: voice.Locale ?? "")
        }
    }

    private func listMinimaxVoices(service: DeviceTTSService, secrets: [String: String]) async throws -> [InstanceSpeechVoice] {
        guard let apiKey = secrets["apiKey"], !apiKey.isEmpty else { return [] }
        let base = resolvedBaseURL(service) ?? "https://api.minimaxi.com"
        guard let url = URL(string: joinURL(base, suffix: "/v1/get_voice")) else {
            throw DeviceTTSError.invalidConfiguration(bookDockText("接口地址格式无效。"))
        }
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.setValue("Bearer \(apiKey)", forHTTPHeaderField: "Authorization")
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: ["voice_type": "all"])
        let (data, response) = try await session.data(for: request)
        try ensureSuccess(response, providerName: "MiniMax")
        struct MiniMaxVoice: Decodable {
            let voice_id: String?
            let voice_name: String?
        }
        struct MiniMaxVoiceResponse: Decodable {
            let system_voice: [MiniMaxVoice]?
        }
        let decoded = try JSONDecoder().decode(MiniMaxVoiceResponse.self, from: data)
        return (decoded.system_voice ?? []).compactMap { voice in
            guard let id = voice.voice_id, !id.isEmpty else { return nil }
            return InstanceSpeechVoice(id: id, name: voice.voice_name ?? id, lang: "")
        }
    }

    // MARK: - Synthesis (7 Providers)

    func synthesize(
        service: DeviceTTSService,
        secrets: [String: String],
        text: String,
        voice: String?,
        rate: Double
    ) async throws -> InstanceSpeechAudio {
        let audioData: Data
        switch service.canonicalProvider {
        case "openai":
            audioData = try await synthesizeOpenAI(service: service, secrets: secrets, text: text, voice: voice, rate: rate)
        case "azure":
            audioData = try await synthesizeAzure(service: service, secrets: secrets, text: text, voice: voice, rate: rate)
        case "aliyun":
            audioData = try await synthesizeAliyun(service: service, secrets: secrets, text: text, voice: voice, rate: rate)
        case "dashscope":
            audioData = try await synthesizeDashscope(service: service, secrets: secrets, text: text, voice: voice)
        case "minimax":
            audioData = try await synthesizeMinimax(service: service, secrets: secrets, text: text, voice: voice, rate: rate)
        case "mimo":
            audioData = try await synthesizeMimo(service: service, secrets: secrets, text: text, voice: voice)
        case "volcengine":
            audioData = try await synthesizeVolcengine(service: service, secrets: secrets, text: text, voice: voice, rate: rate)
        default:
            throw DeviceTTSError.providerFailed("Unsupported TTS provider: \(service.provider)")
        }
        guard !audioData.isEmpty, audioData.count <= Self.maxAudioBytes else {
            throw DeviceTTSError.invalidAudio
        }
        return InstanceSpeechAudio(data: audioData, boundaries: [])
    }

    private func synthesizeOpenAI(
        service: DeviceTTSService,
        secrets: [String: String],
        text: String,
        voice: String?,
        rate: Double
    ) async throws -> Data {
        guard let base = resolvedBaseURL(service),
              let model = trimmedNonEmpty(service.model),
              let apiKey = trimmedNonEmpty(secrets["apiKey"]),
              let url = URL(string: joinURL(base, suffix: "/audio/speech")) else {
            throw DeviceTTSError.missingCredentials
        }
        var body: [String: Any] = [
            "model": model,
            "input": text,
            "voice": trimmedNonEmpty(voice) ?? trimmedNonEmpty(service.defaultVoice) ?? "alloy",
            "response_format": "mp3",
            "speed": rate,
        ]
        if let instructions = trimmedNonEmpty(service.options["instructions"]?.stringValue) {
            body["instructions"] = instructions
        }
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.setValue("Bearer \(apiKey)", forHTTPHeaderField: "Authorization")
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (data, response) = try await session.data(for: request)
        try ensureSuccess(response, providerName: "OpenAI")
        return data
    }

    private func synthesizeAzure(
        service: DeviceTTSService,
        secrets: [String: String],
        text: String,
        voice: String?,
        rate: Double
    ) async throws -> Data {
        guard let region = trimmedNonEmpty(service.options["region"]?.stringValue),
              let apiKey = trimmedNonEmpty(secrets["apiKey"]) else {
            throw DeviceTTSError.missingCredentials
        }
        let urlString = trimmedNonEmpty(service.baseUrl) ?? "https://\(region).tts.speech.microsoft.com/cognitiveservices/v1"
        guard let url = URL(string: urlString) else {
            throw DeviceTTSError.invalidConfiguration(bookDockText("接口地址格式无效。"))
        }
        let selectedVoice = trimmedNonEmpty(voice) ?? trimmedNonEmpty(service.defaultVoice) ?? "zh-CN-XiaoxiaoNeural"
        let ssml = "<speak version=\"1.0\" xml:lang=\"zh-CN\"><voice name=\"\(xmlEscape(selectedVoice))\"><prosody rate=\"\(ratePercent(rate))\">\(xmlEscape(text))</prosody></voice></speak>"
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.setValue(apiKey, forHTTPHeaderField: "Ocp-Apim-Subscription-Key")
        request.setValue("application/ssml+xml", forHTTPHeaderField: "Content-Type")
        request.setValue("audio-24khz-48kbitrate-mono-mp3", forHTTPHeaderField: "X-Microsoft-OutputFormat")
        request.setValue("Bookdock", forHTTPHeaderField: "User-Agent")
        request.httpBody = Data(ssml.utf8)
        let (data, response) = try await session.data(for: request)
        try ensureSuccess(response, providerName: "Azure")
        return data
    }

    private func aliyunToken(accessKeyId: String, accessKeySecret: String) async throws -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = TimeZone(secondsFromGMT: 0)
        formatter.dateFormat = "yyyy-MM-dd'T'HH:mm:ss'Z'"
        let timestamp = formatter.string(from: Date())
        let params: [String: String] = [
            "AccessKeyId": accessKeyId,
            "Action": "CreateToken",
            "Format": "JSON",
            "RegionId": "cn-shanghai",
            "SignatureMethod": "HMAC-SHA1",
            "SignatureNonce": UUID().uuidString.lowercased(),
            "SignatureVersion": "1.0",
            "Timestamp": timestamp,
            "Version": "2019-02-28",
        ]
        let query = params.keys.sorted().map { key in
            "\(percentEncode(key))=\(percentEncode(params[key] ?? ""))"
        }.joined(separator: "&")
        let stringToSign = "GET&%2F&\(percentEncode(query))"
        let key = SymmetricKey(data: Data("\(accessKeySecret)&".utf8))
        let mac = HMAC<Insecure.SHA1>.authenticationCode(for: Data(stringToSign.utf8), using: key)
        let signature = Data(mac).base64EncodedString()
        guard let url = URL(string: "https://nls-meta.cn-shanghai.aliyuncs.com/?Signature=\(percentEncode(signature))&\(query)") else {
            throw DeviceTTSError.providerFailed("Aliyun token URL invalid")
        }
        var request = URLRequest(url: url)
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        let (data, response) = try await session.data(for: request)
        try ensureSuccess(response, providerName: "Aliyun Token")
        struct TokenResponse: Decodable {
            struct TokenBody: Decodable { let Id: String? }
            let Token: TokenBody?
        }
        let decoded = try JSONDecoder().decode(TokenResponse.self, from: data)
        guard let token = decoded.Token?.Id, !token.isEmpty else {
            throw DeviceTTSError.providerFailed("Aliyun token response is invalid")
        }
        return token
    }

    private func synthesizeAliyun(
        service: DeviceTTSService,
        secrets: [String: String],
        text: String,
        voice: String?,
        rate: Double
    ) async throws -> Data {
        guard let appKey = trimmedNonEmpty(secrets["appKey"]),
              let accessKeyId = trimmedNonEmpty(secrets["accessKeyId"]),
              let accessKeySecret = trimmedNonEmpty(secrets["accessKeySecret"]) else {
            throw DeviceTTSError.missingCredentials
        }
        let token = try await aliyunToken(accessKeyId: accessKeyId, accessKeySecret: accessKeySecret)
        let urlString = resolvedBaseURL(service) ?? "https://nls-gateway.aliyuncs.com/stream/v1/tts"
        guard let url = URL(string: urlString) else {
            throw DeviceTTSError.invalidConfiguration(bookDockText("接口地址格式无效。"))
        }
        let speechRate = max(-500, min(500, Int(((rate - 1) * 500).rounded())))
        let body: [String: Any] = [
            "appkey": appKey,
            "token": token,
            "text": text,
            "format": "mp3",
            "sample_rate": 16000,
            "voice": trimmedNonEmpty(voice) ?? trimmedNonEmpty(service.defaultVoice) ?? "xiaoyun",
            "speech_rate": speechRate,
            "pitch_rate": 0,
        ]
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (data, response) = try await session.data(for: request)
        try ensureSuccess(response, providerName: "Aliyun")
        return data
    }

    private func synthesizeDashscope(
        service: DeviceTTSService,
        secrets: [String: String],
        text: String,
        voice: String?
    ) async throws -> Data {
        guard let model = trimmedNonEmpty(service.model),
              let apiKey = trimmedNonEmpty(secrets["apiKey"]) else {
            throw DeviceTTSError.missingCredentials
        }
        let base = resolvedBaseURL(service) ?? "https://dashscope.aliyuncs.com"
        guard let url = URL(string: joinURL(base, suffix: "/api/v1/services/aigc/multimodal-generation/generation")) else {
            throw DeviceTTSError.invalidConfiguration(bookDockText("接口地址格式无效。"))
        }
        let body: [String: Any] = [
            "model": model,
            "input": [
                "text": text,
                "voice": trimmedNonEmpty(voice) ?? trimmedNonEmpty(service.defaultVoice) ?? "Cherry",
            ],
        ]
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.setValue("Bearer \(apiKey)", forHTTPHeaderField: "Authorization")
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue("enable", forHTTPHeaderField: "X-DashScope-SSE")
        request.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (data, response) = try await session.data(for: request)
        try ensureSuccess(response, providerName: "DashScope")
        let raw = String(decoding: data, as: UTF8.self)
        var pcm = Data()
        for line in raw.components(separatedBy: .newlines) {
            let trimmed = line.hasPrefix("data:") ? line.dropFirst(5).trimmingCharacters(in: .whitespaces) : line.trimmingCharacters(in: .whitespaces)
            if trimmed.isEmpty || trimmed == "[DONE]" { continue }
            guard let jsonData = trimmed.data(using: .utf8),
                  let object = try? JSONSerialization.jsonObject(with: jsonData) as? [String: Any],
                  let output = object["output"] as? [String: Any],
                  let audio = output["audio"] as? [String: Any],
                  let encoded = audio["data"] as? String,
                  let chunk = Data(base64Encoded: encoded) else { continue }
            pcm.append(chunk)
        }
        guard !pcm.isEmpty else { throw DeviceTTSError.invalidAudio }
        return pcmToWav(pcm, sampleRate: 24000)
    }

    private func synthesizeMinimax(
        service: DeviceTTSService,
        secrets: [String: String],
        text: String,
        voice: String?,
        rate: Double
    ) async throws -> Data {
        guard let model = trimmedNonEmpty(service.model),
              let apiKey = trimmedNonEmpty(secrets["apiKey"]) else {
            throw DeviceTTSError.missingCredentials
        }
        let base = resolvedBaseURL(service) ?? "https://api.minimaxi.com"
        guard let url = URL(string: joinURL(base, suffix: "/v1/t2a_v2")) else {
            throw DeviceTTSError.invalidConfiguration(bookDockText("接口地址格式无效。"))
        }
        let body: [String: Any] = [
            "model": model,
            "text": text,
            "stream": false,
            "voice_setting": [
                "voice_id": trimmedNonEmpty(voice) ?? trimmedNonEmpty(service.defaultVoice) ?? "Chinese (Mandarin)_Male_Announcer",
                "speed": max(0.5, min(2.0, rate)),
                "vol": 1,
                "pitch": 0,
            ],
            "audio_setting": [
                "sample_rate": 32000,
                "format": "mp3",
            ],
        ]
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.setValue("Bearer \(apiKey)", forHTTPHeaderField: "Authorization")
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (data, response) = try await session.data(for: request)
        try ensureSuccess(response, providerName: "MiniMax")
        guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw DeviceTTSError.invalidAudio
        }
        let nested = root["data"] as? [String: Any]
        guard let encoded = (nested?["audio"] as? String) ?? (root["audio"] as? String), !encoded.isEmpty else {
            throw DeviceTTSError.invalidAudio
        }
        if let hex = decodeHex(encoded) {
            return hex
        }
        guard let decoded = Data(base64Encoded: encoded), !decoded.isEmpty else {
            throw DeviceTTSError.invalidAudio
        }
        return decoded
    }

    private func synthesizeMimo(
        service: DeviceTTSService,
        secrets: [String: String],
        text: String,
        voice: String?
    ) async throws -> Data {
        guard let model = trimmedNonEmpty(service.model),
              let apiKey = trimmedNonEmpty(secrets["apiKey"]) else {
            throw DeviceTTSError.missingCredentials
        }
        let base = resolvedBaseURL(service) ?? "https://api.xiaomimimo.com/v1"
        guard let url = URL(string: joinURL(base, suffix: "/chat/completions")) else {
            throw DeviceTTSError.invalidConfiguration(bookDockText("接口地址格式无效。"))
        }
        let body: [String: Any] = [
            "model": model,
            "messages": [["role": "assistant", "content": text]],
            "audio": [
                "format": "wav",
                "voice": trimmedNonEmpty(voice) ?? trimmedNonEmpty(service.defaultVoice) ?? "冰糖",
            ],
        ]
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.setValue(apiKey, forHTTPHeaderField: "api-key")
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (data, response) = try await session.data(for: request)
        try ensureSuccess(response, providerName: "MiMo")
        guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw DeviceTTSError.invalidAudio
        }
        if let errorObj = root["error"] as? [String: Any], let msg = errorObj["message"] as? String, !msg.isEmpty {
            throw DeviceTTSError.providerFailed(msg)
        }
        let choices = root["choices"] as? [[String: Any]]
        let message = choices?.first?["message"] as? [String: Any]
        let audio = message?["audio"] as? [String: Any]
        guard let encoded = audio?["data"] as? String, let wav = Data(base64Encoded: encoded), !wav.isEmpty else {
            throw DeviceTTSError.invalidAudio
        }
        return wav
    }

    private func synthesizeVolcengine(
        service: DeviceTTSService,
        secrets: [String: String],
        text: String,
        voice: String?,
        rate: Double
    ) async throws -> Data {
        guard let apiKey = trimmedNonEmpty(secrets["apiKey"]) else {
            throw DeviceTTSError.missingCredentials
        }
        let urlString = resolvedBaseURL(service) ?? "https://openspeech.bytedance.com/api/v3/tts/unidirectional"
        guard let url = URL(string: urlString) else {
            throw DeviceTTSError.invalidConfiguration(bookDockText("接口地址格式无效。"))
        }
        let resourceId = trimmedNonEmpty(service.options["resourceId"]?.stringValue) ?? "seed-tts-2.0"
        let body: [String: Any] = [
            "req_params": [
                "text": text,
                "speaker": trimmedNonEmpty(voice) ?? trimmedNonEmpty(service.defaultVoice) ?? "zh_male_ruyaqingnian_uranus_bigtts",
                "audio_params": [
                    "format": "pcm",
                    "sample_rate": 24000,
                    "speech_rate": Int((rate * 100).rounded()),
                ],
            ],
        ]
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue(apiKey, forHTTPHeaderField: "X-Api-Key")
        request.setValue(resourceId, forHTTPHeaderField: "X-Api-Resource-Id")
        request.setValue(UUID().uuidString.lowercased(), forHTTPHeaderField: "X-Api-Request-Id")
        request.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (data, response) = try await session.data(for: request)
        try ensureSuccess(response, providerName: "Volcengine")
        let raw = String(decoding: data, as: UTF8.self)
        var pcm = Data()
        var completed = false
        for line in raw.components(separatedBy: .newlines) {
            let trimmed = line.trimmingCharacters(in: .whitespacesAndNewlines)
            if trimmed.isEmpty { continue }
            guard let jsonData = trimmed.data(using: .utf8),
                  let event = try? JSONSerialization.jsonObject(with: jsonData) as? [String: Any] else { continue }
            let code = event["code"] as? Int
            if code == 20_000_000 {
                completed = true
                break
            }
            if code != 0 {
                let message = (event["message"] as? String) ?? "Volcengine error \(code ?? -1)"
                throw DeviceTTSError.providerFailed(message)
            }
            if let encoded = event["data"] as? String, let chunk = Data(base64Encoded: encoded) {
                pcm.append(chunk)
            }
        }
        guard completed, !pcm.isEmpty else { throw DeviceTTSError.invalidAudio }
        return pcmToWav(pcm, sampleRate: 24000)
    }

    // MARK: - Native Edge TTS

    func synthesizeEdge(text: String, voice: String?, rate: Double) async throws -> InstanceSpeechAudio {
        let selectedVoice = trimmedNonEmpty(voice) ?? "zh-CN-XiaoxiaoNeural"
        let clampedRate = min(2.0, max(0.5, rate))
        let connectionId = UUID().uuidString.replacingOccurrences(of: "-", with: "").lowercased()
        let gec = Self.generateEdgeSecMsGec()
        var components = URLComponents(string: Self.edgeSpeechURL)!
        components.queryItems = [
            URLQueryItem(name: "ConnectionId", value: connectionId),
            URLQueryItem(name: "TrustedClientToken", value: Self.edgeAPIToken),
            URLQueryItem(name: "Sec-MS-GEC", value: gec),
            URLQueryItem(name: "Sec-MS-GEC-Version", value: "2-\(Self.edgeChromiumVersion)"),
        ]
        guard let url = components.url else {
            throw DeviceTTSError.providerFailed("Invalid Edge TTS URL")
        }
        var request = URLRequest(url: url)
        request.setValue("*/*", forHTTPHeaderField: "Accept")
        request.setValue("en-US,en;q=0.9", forHTTPHeaderField: "Accept-Language")
        request.setValue("no-cache", forHTTPHeaderField: "Cache-Control")
        request.setValue("chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold", forHTTPHeaderField: "Origin")
        request.setValue("no-cache", forHTTPHeaderField: "Pragma")
        let muid = UUID().uuidString.replacingOccurrences(of: "-", with: "").uppercased()
        request.setValue("muid=\(muid);", forHTTPHeaderField: "Cookie")
        request.setValue(
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/\(Self.edgeChromiumMajorVersion).0.0.0 Safari/537.36 Edg/\(Self.edgeChromiumMajorVersion).0.0.0",
            forHTTPHeaderField: "User-Agent"
        )

        let task = session.webSocketTask(with: request)
        task.resume()
        defer { task.cancel(with: .normalClosure, reason: nil) }

        let dateString = ISO8601DateFormatter().string(from: Date())
        let configPayload = """
        {"context":{"synthesis":{"audio":{"metadataoptions":{"sentenceBoundaryEnabled":false,"wordBoundaryEnabled":true},"outputFormat":"audio-24khz-48kbitrate-mono-mp3"}}}}
        """
        let configFrame = "Content-Type: application/json; charset=utf-8\r\nPath: speech.config\r\nX-Timestamp: \(dateString)\r\n\r\n\(configPayload)"
        let langParts = selectedVoice.split(separator: "-")
        let lang = langParts.count >= 2 ? "\(langParts[0])-\(langParts[1])" : "zh-CN"
        let ssml = "<speak version=\"1.0\" xmlns=\"http://www.w3.org/2001/10/synthesis\" xml:lang=\"\(lang)\"><voice name=\"\(xmlEscape(selectedVoice))\"><prosody rate=\"\(ratePercent(clampedRate))\" pitch=\"0Hz\">\(xmlEscape(text))</prosody></voice></speak>"
        let ssmlFrame = "Content-Type: application/ssml+xml\r\nPath: ssml\r\nX-RequestId: \(connectionId)\r\nX-Timestamp: \(dateString)\r\n\r\n\(ssml)"

        try await task.send(.string(configFrame))
        try await task.send(.string(ssmlFrame))

        var audio = Data()
        var boundaries: [InstanceSpeechAudio.Boundary] = []

        while true {
            try Task.checkCancellation()
            let message = try await task.receive()
            switch message {
            case .string(let textMessage):
                let parsed = Self.parseEdgeTextFrame(textMessage)
                if parsed.path == "audio.metadata" {
                    boundaries.append(contentsOf: Self.parseEdgeWordBoundaries(parsed.body))
                } else if parsed.path == "turn.end" {
                    guard !audio.isEmpty else { throw DeviceTTSError.invalidAudio }
                    return InstanceSpeechAudio(data: audio, boundaries: boundaries)
                }
            case .data(let binaryData):
                if let parsed = Self.parseEdgeBinaryFrame(binaryData) {
                    if parsed.path == "audio", !parsed.body.isEmpty {
                        audio.append(parsed.body)
                    } else if parsed.path == "audio.metadata" {
                        boundaries.append(contentsOf: Self.parseEdgeWordBoundaries(String(decoding: parsed.body, as: UTF8.self)))
                    }
                }
            @unknown default:
                break
            }
        }
    }

    private static func parseEdgeHeaders(_ text: String) -> [String: String] {
        var result: [String: String] = [:]
        for line in text.components(separatedBy: .newlines) {
            guard let colon = line.firstIndex(of: ":") else { continue }
            let key = line[..<colon].trimmingCharacters(in: .whitespaces).lowercased()
            let value = line[line.index(after: colon)...].trimmingCharacters(in: .whitespaces)
            result[key] = value
        }
        return result
    }

    private static func parseEdgeTextFrame(_ message: String) -> (path: String?, body: String) {
        if let range = message.range(of: "\r\n\r\n") ?? message.range(of: "\n\n") {
            let headerPart = String(message[..<range.lowerBound])
            let bodyPart = String(message[range.upperBound...])
            return (parseEdgeHeaders(headerPart)["path"], bodyPart)
        }
        return (parseEdgeHeaders(message)["path"], "")
    }

    private static func parseEdgeBinaryFrame(_ data: Data) -> (path: String?, body: Data)? {
        guard data.count >= 2 else { return nil }
        let headerLength = Int(UInt16(data[data.startIndex]) << 8 | UInt16(data[data.startIndex + 1]))
        let bodyStart = headerLength + 2
        guard bodyStart <= data.count else { return nil }
        let headerData = data.subdata(in: 2..<bodyStart)
        let headerText = String(decoding: headerData, as: UTF8.self)
        let bodyData = data.subdata(in: bodyStart..<data.count)
        return (parseEdgeHeaders(headerText)["path"], bodyData)
    }

    private static func parseEdgeWordBoundaries(_ body: String) -> [InstanceSpeechAudio.Boundary] {
        guard let data = body.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let metadata = root["Metadata"] as? [[String: Any]] else { return [] }
        return metadata.compactMap { item in
            guard (item["Type"] as? String) == "WordBoundary",
                  let payload = item["Data"] as? [String: Any],
                  let offset = payload["Offset"] as? Double, offset.isFinite, offset >= 0,
                  let textObj = payload["text"] as? [String: Any],
                  let word = textObj["Text"] as? String, !word.isEmpty else { return nil }
            let duration = (payload["Duration"] as? Double).flatMap { $0.isFinite && $0 > 0 ? $0 : nil } ?? 0
            return InstanceSpeechAudio.Boundary(offset: offset, duration: duration, text: word)
        }
    }

    private static func generateEdgeSecMsGec(unixTimestamp: Double = Date().timeIntervalSince1970) -> String {
        var seconds = unixTimestamp + edgeGECEpochOffsetSeconds
        seconds -= seconds.truncatingRemainder(dividingBy: 300)
        let ticks = String(format: "%.0f", seconds * 10_000_000)
        let input = Array("\(ticks)\(edgeAPIToken)".utf8)
        var hasher = SHA256()
        hasher.update(data: Data(edgeGECSalt.utf8))
        hasher.update(data: Data(input))
        let digest = Array(hasher.finalize())
        let cs64 = cs64Digest(input: input, digest: digest)
        return "\(toUpperHex(cs64))-\(toUpperHex(digest))"
    }

    private static func cs64Digest(input: [UInt8], digest: [UInt8]) -> [UInt8] {
        let coefficients: [(UInt32, UInt32)] = [
            (0xe82e91b1, 0xb32700d0), (0x44de24c6, 0x88dff51d), (0x3beb65bc, 0x29514038), (0xc89c5933, 0xb328cbdf),
            (0x8d1ec211, 0xd405b4d5), (0x314ef5d5, 0x26e55f3c), (0xe92491b1, 0x607801c6), (0xf0a5b9d5, 0x82b2c1fb),
            (0x06064cf3, 0xfa51a3da), (0xda79fa60, 0x207cc464), (0xbed20560, 0x3c3c74f3), (0x89f9c9f8, 0xd2d14b61),
            (0x35fa38c6, 0xbb04a2c1), (0xcb49e3c6, 0xc5626167),
        ]
        func rot16(_ value: UInt32) -> UInt32 { (value << 16) | (value >> 16) }

        let keyA: UInt32 = (UInt32(digest[0]) | (UInt32(digest[1]) << 8) | (UInt32(digest[2]) << 16) | (UInt32(digest[3]) << 24)) | 1
        let keyB: UInt32 = (UInt32(digest[4]) | (UInt32(digest[5]) << 8) | (UInt32(digest[6]) << 16) | (UInt32(digest[7]) << 24)) | 1
        let factorA = keyA &* 0x82893933
        let factorB = keyB &* 0x82893933

        var terms = coefficients.enumerated().map { index, pair in
            pair.0 &* (index % 2 == 0 ? factorA : factorB)
        }
        var offsets = coefficients.map(\.1)

        var bytes: [UInt8] = [0] + input
        while bytes.count % 4 != 0 { bytes.append(0) }
        var words: [UInt32] = []
        for i in stride(from: 0, to: bytes.count, by: 4) {
            let word = UInt32(bytes[i]) | (UInt32(bytes[i + 1]) << 8) | (UInt32(bytes[i + 2]) << 16) | (UInt32(bytes[i + 3]) << 24)
            words.append(word)
        }
        if words.count % 2 != 0 { words.append(0) }

        for (index, word) in words.enumerated() {
            let term = word &* (index % 2 == 0 ? keyA : keyB)
            var offset = rot16(word) &* (index % 2 == 0 ? 0xef0569fb : 0xc31713db)
            if index == 0 {
                terms.append(term &+ (0xf2f90b1a &* factorA))
                offset = offset &+ 0x0b1a0000
            } else {
                terms.append(term)
            }
            offsets.append(offset)
        }

        var sumSwaps: UInt32 = 0
        var lastSwap: UInt32 = 0
        var state: UInt32 = 0
        var accumulator: UInt32 = 0
        for i in stride(from: 0, to: terms.count, by: 2) {
            var value = rot16(offsets[i] &+ terms[i])
            var mixed = value &* 0x76f50f34
            sumSwaps = sumSwaps &+ (rot16(mixed) &* 0xc3efea97) &+ mixed
            value = rot16(offsets[i + 1] &+ terms[i + 1])
            mixed = value &* 0x1881ce3c
            lastSwap = (rot16(mixed) &* 0x35bd1ec9) &+ mixed
            sumSwaps = sumSwaps &+ lastSwap

            state = (state &* keyA) &+ terms[i]
            for factor: UInt32 in [0xcf98b111, 0x87085b9f, 0x12ceb96d, 0x257e1d83] {
                state = rot16(state) &* factor
            }
            accumulator = accumulator &+ state
            var next = (state &* keyB) &+ terms[i + 1]
            next = rot16(next) &* 0xa27416f5
            next = rot16(next) &* 0xd38396ff
            state = rot16(rot16(next) &* 0x7c932b89) &* 0xbfa49f69
            accumulator = accumulator &+ state
        }

        let outputWords = [lastSwap ^ state, sumSwaps ^ accumulator]
        var result = [UInt8](repeating: 0, count: 8)
        for (index, word) in outputWords.enumerated() {
            result[index * 4] = UInt8(word & 0xff)
            result[index * 4 + 1] = UInt8((word >> 8) & 0xff)
            result[index * 4 + 2] = UInt8((word >> 16) & 0xff)
            result[index * 4 + 3] = UInt8((word >> 24) & 0xff)
        }
        return result
    }

    private static func toUpperHex(_ bytes: [UInt8]) -> String {
        bytes.map { String(format: "%02X", $0) }.joined()
    }

    // MARK: - Helpers

    private func resolvedBaseURL(_ service: DeviceTTSService) -> String? {
        if let custom = trimmedNonEmpty(service.baseUrl) { return custom }
        return TTSProviderPreset.preset(for: service.canonicalProvider)?.defaultBaseURL
    }

    private func trimmedNonEmpty(_ value: String?) -> String? {
        guard let trimmed = value?.trimmingCharacters(in: .whitespacesAndNewlines), !trimmed.isEmpty else { return nil }
        return trimmed
    }

    private func joinURL(_ base: String, suffix: String) -> String {
        let normalized = base.replacingOccurrences(of: "/+$", with: "", options: .regularExpression)
        return normalized.lowercased().hasSuffix(suffix.lowercased()) ? normalized : "\(normalized)\(suffix)"
    }

    private func xmlEscape(_ value: String) -> String {
        value
            .replacingOccurrences(of: "&", with: "&amp;")
            .replacingOccurrences(of: "<", with: "&lt;")
            .replacingOccurrences(of: ">", with: "&gt;")
            .replacingOccurrences(of: "\"", with: "&quot;")
            .replacingOccurrences(of: "'", with: "&apos;")
    }

    private func ratePercent(_ rate: Double) -> String {
        let delta = Int(((rate - 1) * 100).rounded())
        return "\(delta >= 0 ? "+" : "")\(delta)%"
    }

    private func percentEncode(_ value: String) -> String {
        var allowed = CharacterSet.alphanumerics
        allowed.insert(charactersIn: "-._~")
        return value.addingPercentEncoding(withAllowedCharacters: allowed) ?? value
    }

    private func ensureSuccess(_ response: URLResponse, providerName: String) throws {
        guard let http = response as? HTTPURLResponse else {
            throw DeviceTTSError.providerFailed("\(providerName) returned an invalid response")
        }
        guard (200...299).contains(http.statusCode) else {
            throw DeviceTTSError.providerFailed("\(providerName) returned HTTP \(http.statusCode)")
        }
    }

    private func pcmToWav(_ pcm: Data, sampleRate: UInt32, channels: UInt16 = 1) -> Data {
        var header = Data(capacity: 44)
        func appendLE<T: FixedWidthInteger>(_ value: T) {
            var le = value.littleEndian
            withUnsafeBytes(of: &le) { header.append(contentsOf: $0) }
        }
        header.append(contentsOf: "RIFF".utf8)
        appendLE(UInt32(36 + pcm.count))
        header.append(contentsOf: "WAVE".utf8)
        header.append(contentsOf: "fmt ".utf8)
        appendLE(UInt32(16))
        appendLE(UInt16(1))
        appendLE(channels)
        appendLE(sampleRate)
        appendLE(sampleRate * UInt32(channels) * 2)
        appendLE(channels * 2)
        appendLE(UInt16(16))
        header.append(contentsOf: "data".utf8)
        appendLE(UInt32(pcm.count))
        header.append(pcm)
        return header
    }

    private func decodeHex(_ value: String) -> Data? {
        guard value.count % 2 == 0, !value.isEmpty else { return nil }
        var bytes = Data(capacity: value.count / 2)
        var index = value.startIndex
        while index < value.endIndex {
            let next = value.index(index, offsetBy: 2)
            guard let byte = UInt8(value[index..<next], radix: 16) else { return nil }
            bytes.append(byte)
            index = next
        }
        return bytes
    }
}

// MARK: - DeviceTTSStore

final class DeviceTTSStore {
    private struct PersistedState: Codable {
        var services: [DeviceTTSService] = []
    }

    static let shared = DeviceTTSStore(directory: .applicationSupportDirectory.appending(component: "BookDock"))

    private let file: URL
    private let provider = DeviceTTSProvider()
    private let queue = DispatchQueue(label: "BookDock.DeviceTTSStore")

    init(directory: URL) {
        file = directory.appending(component: "reader-tts.json")
    }

    private static func accountScope(_ account: ServerAccount) -> String {
        ReadingContent.hash([account.instance.absoluteString, account.id])
    }

    private func read() throws -> PersistedState {
        do {
            let data = try Data(contentsOf: file)
            return try JSONDecoder().decode(PersistedState.self, from: data)
        } catch let error as CocoaError where error.code == .fileReadNoSuchFile {
            return PersistedState()
        }
    }

    private func write(_ state: PersistedState) throws {
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        try JSONEncoder().encode(state).write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    private func update(_ mutate: (inout PersistedState) throws -> Void) throws {
        try queue.sync {
            var state = try read()
            try mutate(&state)
            try write(state)
        }
    }

    func standaloneServices() -> [DeviceTTSService] {
        queue.sync {
            ((try? read().services) ?? []).filter { $0.remoteID == nil }
        }
    }

    func service(id: UUID) -> DeviceTTSService? {
        queue.sync {
            ((try? read().services) ?? []).first { $0.id == id }
        }
    }

    func syncedService(forRemoteID remoteID: String, account: ServerAccount) -> DeviceTTSService? {
        let scope = Self.accountScope(account)
        return queue.sync {
            ((try? read().services) ?? []).first { $0.remoteID == remoteID && $0.accountScope == scope }
        }
    }

    func hasCredentials(for service: DeviceTTSService) -> Bool {
        provider.hasCredentials(for: service)
    }

    func loadSecrets(for service: DeviceTTSService) throws -> [String: String] {
        try provider.loadSecrets(for: service)
    }

    func saveStandaloneService(_ service: DeviceTTSService, secrets: [String: String]?) throws {
        var existingSecrets: [String: String] = [:]
        if let existing = self.service(id: service.id) {
            existingSecrets = (try? provider.loadSecrets(for: existing)) ?? [:]
        }
        var mergedSecrets = existingSecrets
        if let secrets {
            for (key, value) in secrets {
                let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
                if !trimmed.isEmpty { mergedSecrets[key] = trimmed }
            }
        }
        try service.validate(secrets: mergedSecrets, requireSecrets: true)
        try update { state in
            if let index = state.services.firstIndex(where: { $0.id == service.id }) {
                state.services[index] = service
            } else {
                state.services.append(service)
            }
        }
        try provider.saveSecrets(mergedSecrets, for: service)
    }

    func setEnabled(_ id: UUID, enabled: Bool) throws {
        try update { state in
            guard let index = state.services.firstIndex(where: { $0.id == id }) else { return }
            state.services[index].enabled = enabled
        }
    }

    func reorderStandaloneServices(_ orderedIDs: [UUID]) throws {
        try update { state in
            let standalone = state.services.filter { $0.remoteID == nil }
            let synced = state.services.filter { $0.remoteID != nil }
            let byID = Dictionary(uniqueKeysWithValues: standalone.map { ($0.id, $0) })
            var reordered: [DeviceTTSService] = orderedIDs.compactMap { byID[$0] }
            let seen = Set(reordered.map(\.id))
            reordered.append(contentsOf: standalone.filter { !seen.contains($0.id) })
            state.services = reordered + synced
        }
    }

    func deleteService(_ id: UUID) throws {
        try update { state in
            state.services.removeAll { $0.id == id }
        }
        try provider.deleteSecrets(for: id)
    }

    func syncPersonalServices(services: [InstanceSpeechService], account: ServerAccount, server: BookDockServer) async {
        let scope = Self.accountScope(account)
        let personal = services.filter(\.mine)
        let personalIDs = Set(personal.map(\.id))

        for remote in personal {
            do {
                let credential = try await server.ttsDeviceCredential(remote.id)
                guard server.account == account else { return }
                let existing = syncedService(forRemoteID: remote.id, account: account)
                var synced = existing ?? DeviceTTSService(
                    name: remote.name,
                    provider: TTSProviderPreset.canonicalProvider(credential.provider),
                    baseUrl: credential.baseUrl,
                    model: credential.model,
                    defaultVoice: credential.defaultVoice,
                    options: credential.options,
                    enabled: remote.enabled,
                    remoteID: remote.id,
                    accountScope: scope
                )
                synced.name = remote.name
                synced.provider = TTSProviderPreset.canonicalProvider(credential.provider)
                synced.baseUrl = credential.baseUrl
                synced.model = credential.model
                synced.defaultVoice = credential.defaultVoice
                synced.options = credential.options
                synced.enabled = remote.enabled
                synced.remoteID = remote.id
                synced.accountScope = scope

                try update { state in
                    if let index = state.services.firstIndex(where: { $0.id == synced.id }) {
                        state.services[index] = synced
                    } else {
                        state.services.append(synced)
                    }
                }
                try provider.saveSecrets(credential.secrets, for: synced)
            } catch {
                // Keep existing credentials on transient / 401 / 403 / 404 failures;
                // older servers without device-credential fall back to server synthesis.
                continue
            }
        }

        let staleIDs: [UUID] = queue.sync {
            ((try? read().services) ?? [])
                .filter { $0.accountScope == scope && !personalIDs.contains($0.remoteID ?? "") }
                .map(\.id)
        }
        for id in staleIDs {
            try? deleteService(id)
        }
    }

    func clearPersonalServices(for account: ServerAccount) {
        let scope = Self.accountScope(account)
        let ids: [UUID] = queue.sync {
            ((try? read().services) ?? [])
                .filter { $0.accountScope == scope }
                .map(\.id)
        }
        for id in ids {
            try? deleteService(id)
        }
    }

    func synthesize(service: DeviceTTSService, text: String, voice: String?, rate: Double) async throws -> InstanceSpeechAudio {
        let secrets = try provider.loadSecrets(for: service)
        return try await provider.synthesize(service: service, secrets: secrets, text: text, voice: voice, rate: rate)
    }

    func testDraft(service: DeviceTTSService, secrets: [String: String]) async throws {
        var resolvedSecrets = secrets
        if let existing = self.service(id: service.id), let stored = try? provider.loadSecrets(for: existing) {
            for (key, value) in stored where (resolvedSecrets[key]?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ?? true) {
                resolvedSecrets[key] = value
            }
        }
        try service.validate(secrets: resolvedSecrets, requireSecrets: true)
        _ = try await provider.synthesize(
            service: service,
            secrets: resolvedSecrets,
            text: "这是一段测试语音。",
            voice: service.defaultVoice,
            rate: 1.0
        )
    }

    func listVoices(for service: DeviceTTSService) async throws -> [InstanceSpeechVoice] {
        let secrets = (try? provider.loadSecrets(for: service)) ?? [:]
        return try await provider.listVoices(for: service, secrets: secrets)
    }

    func synthesizeEdge(text: String, voice: String?, rate: Double) async throws -> InstanceSpeechAudio {
        try await provider.synthesizeEdge(text: text, voice: voice, rate: rate)
    }
}
