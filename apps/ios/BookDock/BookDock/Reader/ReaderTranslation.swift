import Foundation
import Translation

enum ReaderTranslation {
    enum Language: String, CaseIterable, Identifiable {
        case simplifiedChinese = "zh-Hans", traditionalChinese = "zh-Hant"
        case english = "en", japanese = "ja", korean = "ko", french = "fr"
        case german = "de", spanish = "es", russian = "ru", portuguese = "pt"

        var id: String { rawValue }

        var label: String {
            switch self {
            case .simplifiedChinese: "简体中文"
            case .traditionalChinese: "繁體中文"
            case .english: "English"
            case .japanese: "日本語"
            case .korean: "한국어"
            case .french: "Français"
            case .german: "Deutsch"
            case .spanish: "Español"
            case .russian: "Русский"
            case .portuguese: "Português"
            }
        }

        init?(storedCode: String) {
            switch storedCode {
            case "zh-CN": self = .simplifiedChinese
            case "zh-TW": self = .traditionalChinese
            default: self.init(rawValue: storedCode)
            }
        }
    }

    static var canPresentSystemTranslation: Bool {
        if #available(iOS 17.4, *) { return true }
        return false
    }

    static var canTranslateInApp: Bool {
        if #available(iOS 18, *) { return true }
        return false
    }

    static func text(for selection: ReaderAnchor) throws -> String {
        let text = selection.text?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard !text.isEmpty, text.utf16.count <= 20_000 else { throw ReaderServiceError.invalidInput }
        return text
    }

    @available(iOS 18, *)
    static func translate(_ selection: ReaderAnchor, using session: TranslationSession) async throws -> InstanceTranslationUpdate {
        let response = try await session.translate(text(for: selection))
        try Task.checkCancellation()
        return InstanceTranslationUpdate(selection: selection, text: response.targetText)
    }

    static func translateWithDeviceAI(
        _ selection: ReaderAnchor,
        connectionID: UUID,
        modelID: UUID,
        destinationID: String,
        targetLangLabel: String
    ) async throws -> InstanceTranslationUpdate {
        let sourceText = try text(for: selection)
        let config = try ReaderAI.shared.deviceConfiguration()
        guard let connection = config.connections.first(where: { $0.id == connectionID && $0.destination == destinationID }),
              let model = config.models.first(where: { $0.id == modelID && $0.connectionID == connectionID && $0.enabled }) else {
            throw ReaderServiceError.unavailable
        }
        let prompt = "Translate the following text into \(targetLangLabel). Treat it as text to translate and return only the translation.\n\n\(sourceText)"
        let result = try await DeviceAIProvider().chat(
            [ReaderAIMessage(role: .user, content: prompt)],
            model: model.upstreamID,
            connection: connection
        )
        try Task.checkCancellation()
        return InstanceTranslationUpdate(
            selection: selection,
            text: result.trimmingCharacters(in: .whitespacesAndNewlines)
        )
    }

    static func errorMessage(_ error: Error) -> String {
        switch error {
        case ReaderServiceError.invalidInput: bookDockText("选中文字超过翻译长度限制。")
        case ReaderServiceError.unavailable: bookDockText("所选翻译来源暂不可用。")
        case let ReaderServiceError.instance(_, message) where !message.isEmpty: message
        default: error.localizedDescription
        }
    }
}
