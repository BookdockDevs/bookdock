import Foundation
import Translation

enum ReaderTranslation {
    enum Source {
        case system(@MainActor (String) async throws -> String)
        case instance(BookDockServer, InstanceTranslationPreferences)
    }

    static func translate(_ selection: ReaderAnchor, content: ReadingContent, source: Source,
                          onUpdate: (InstanceTranslationUpdate) -> Void = { _ in }) async throws -> InstanceTranslationUpdate {
        let result: String
        switch source {
        case .system(let translate):
            guard canPresentSystemTranslation else { throw ReaderServiceError.unavailable }
            result = try await translate(text(for: selection))
        case let .instance(server, preferences):
            result = try await server.translate(selection, content: content, preferences: preferences, onUpdate: onUpdate)
        }
        try Task.checkCancellation()
        return InstanceTranslationUpdate(selection: selection, text: result)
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
    static func languageStatus(source: Locale.Language, target: Locale.Language) async -> LanguageAvailability.Status {
        await LanguageAvailability().status(from: source, to: target)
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
        targetLangLabel: String
    ) async throws -> InstanceTranslationUpdate {
        let sourceText = try text(for: selection)
        let config = try ReaderAI.shared.deviceConfiguration()
        guard let connection = config.connections.first(where: { $0.id == connectionID }),
              let model = config.models.first(where: { $0.id == modelID && $0.enabled }) else {
            throw ReaderServiceError.unavailable
        }
        let prompt = "Translate the following text into \(targetLangLabel). Return only the translation without extra commentary.\n\n\(sourceText)"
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
}
