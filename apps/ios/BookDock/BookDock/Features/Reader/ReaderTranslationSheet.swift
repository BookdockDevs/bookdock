import SwiftUI
import Translation
import UIKit

enum TranslationEngineChoice: Hashable, Identifiable {
    case system
    case device(connectionID: UUID, modelID: UUID, name: String, connectionName: String)
    case instanceDefault
    case instance(modelID: String, name: String, connectionName: String)

    var id: String {
        switch self {
        case .system: return "system"
        case .device(_, let modelID, _, _): return "device:\(modelID.uuidString)"
        case .instanceDefault: return "instance:default"
        case .instance(let modelID, _, _): return "instance:\(modelID)"
        }
    }

    var label: String {
        switch self {
        case .system: return bookDockText("系统翻译")
        case .device(_, let modelID, let name, _):
            _ = modelID
            return "\(name) · \(bookDockText("本机"))"
        case .instanceDefault: return bookDockText("实例默认 AI")
        case .instance(_, let name, _): return name
        }
    }
}

struct ReaderTranslationSheet: View {
    private static let languageOptions: [(code: String, label: String)] = [
        ("zh-CN", "简体中文"),
        ("zh-TW", "繁體中文"),
        ("en", "English"),
        ("ja", "日本語"),
        ("ko", "한국어"),
        ("fr", "Français"),
        ("de", "Deutsch"),
        ("es", "Español"),
    ]

    let selection: ReaderAnchor
    let server: BookDockServer?
    let onTranslateInstance: (InstanceTranslationPreferences, @escaping (InstanceTranslationUpdate) -> Void) async throws -> InstanceTranslationUpdate

    @Environment(\.dismiss) private var dismiss
    @State private var engines: [TranslationEngineChoice] = ReaderTranslation.canPresentSystemTranslation ? [.system] : []
    @State private var selectedEngine: TranslationEngineChoice = .system
    @State private var targetLang = ReaderPreferencesStore.loadTranslationTargetLang()
    @State private var translating = false
    @State private var translatedText = ""
    @State private var errorMessage: String?
    @State private var showSystemPopup = false
    @State private var systemTrigger = 0

    private var sourceText: String {
        selection.text?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
    }

    private var targetLangLabel: String {
        Self.languageOptions.first { $0.code == targetLang }?.label ?? targetLang
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    HStack(spacing: 10) {
                        Menu {
                            ForEach(engines) { engine in
                                Button {
                                    selectEngine(engine)
                                } label: {
                                    if engine == selectedEngine {
                                        Label(engine.label, systemImage: "checkmark")
                                    } else {
                                        Text(engine.label)
                                    }
                                }
                            }
                        } label: {
                            HStack(spacing: 6) {
                                Image(systemName: "sparkles")
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(.secondary)
                                Text(selectedEngine.label)
                                    .font(.subheadline.weight(.medium))
                                    .lineLimit(1)
                                Spacer(minLength: 4)
                                Image(systemName: "chevron.up.chevron.down")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(.tertiary)
                            }
                            .padding(.horizontal, 12)
                            .frame(height: 38)
                            .background(Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(bookDockText("翻译引擎"))

                        Menu {
                            ForEach(Self.languageOptions, id: \.code) { option in
                                Button {
                                    selectLanguage(option.code)
                                } label: {
                                    if option.code == targetLang {
                                        Label(option.label, systemImage: "checkmark")
                                    } else {
                                        Text(option.label)
                                    }
                                }
                            }
                        } label: {
                            HStack(spacing: 6) {
                                Text(targetLangLabel)
                                    .font(.subheadline.weight(.medium))
                                    .lineLimit(1)
                                Image(systemName: "chevron.up.chevron.down")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(.tertiary)
                            }
                            .padding(.horizontal, 12)
                            .frame(height: 38)
                            .background(Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(bookDockText("目标语言"))
                    }
                    .foregroundStyle(.primary)
                    .listRowInsets(EdgeInsets(top: 10, leading: 16, bottom: 10, trailing: 16))
                    .listRowBackground(Color.clear)
                }

                Section(bookDockText("原文")) {
                    Text(sourceText)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .textSelection(.enabled)
                        .lineLimit(5)
                }

                Section(bookDockText("译文")) {
                    translationResultContent
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle(bookDockText("翻译"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("完成")) {
                        dismiss()
                    }
                }
            }
        }
        .tint(.primary)
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .modifier(SystemTranslationInPlaceModifier(
            active: selectedEngine == .system,
            selection: selection,
            targetLang: targetLang,
            trigger: systemTrigger,
            translating: $translating,
            translatedText: $translatedText,
            errorMessage: $errorMessage
        ))
        .modifier(SystemTranslationLegacyModifier(isPresented: $showSystemPopup, text: sourceText))
        .task {
            await loadEnginesAndTranslate()
        }
    }

    @ViewBuilder
    private var translationResultContent: some View {
        if selectedEngine == .system && !ReaderTranslation.canTranslateInApp {
            if ReaderTranslation.canPresentSystemTranslation {
                Button {
                    showSystemPopup = true
                } label: {
                    Label(bookDockText("打开系统翻译"), systemImage: "translate")
                        .frame(maxWidth: .infinity, alignment: .center)
                }
                .disabled(sourceText.isEmpty)
            } else {
                Text(bookDockText("需要 iOS 17.4 或更高版本以使用系统翻译"))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
        } else if translating && translatedText.isEmpty {
            HStack(spacing: 10) {
                ProgressView()
                Text(bookDockText("正在翻译…"))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
        } else if let errorMessage {
            VStack(alignment: .leading, spacing: 10) {
                Text(errorMessage)
                    .font(.subheadline)
                    .foregroundStyle(.red)
                Button(bookDockText("重试")) {
                    triggerTranslation()
                }
            }
        } else if !translatedText.isEmpty {
            Text(translatedText)
                .font(.body)
                .foregroundStyle(.primary)
                .textSelection(.enabled)

            Button {
                UIPasteboard.general.string = translatedText
            } label: {
                Label(bookDockText("复制译文"), systemImage: "doc.on.doc")
            }
        }
    }

    private func loadEnginesAndTranslate() async {
        var list: [TranslationEngineChoice] = []
        if ReaderTranslation.canPresentSystemTranslation {
            list.append(.system)
        }
        if let deviceOptions = try? ReaderAI.shared.deviceOptions() {
            for option in deviceOptions {
                if case let .device(connectionID, _, modelID, _) = option.destination {
                    list.append(.device(
                        connectionID: connectionID,
                        modelID: modelID,
                        name: option.name,
                        connectionName: option.connectionName
                    ))
                }
            }
        }
        if let server, server.account != nil {
            list.append(.instanceDefault)
            if let status = try? await server.aiStatus() {
                for model in status.models where model.enabled && model.capabilities?.embedding != true {
                    list.append(.instance(modelID: model.id, name: model.name, connectionName: model.connectionName))
                }
            }
            if let prefs = try? await server.translationPreferences() {
                targetLang = prefs.targetLang
                ReaderPreferencesStore.saveTranslationTargetLang(prefs.targetLang)
            }
        }
        engines = list
        let savedID = ReaderPreferencesStore.loadTranslationEngineID()
        if let matched = list.first(where: { $0.id == savedID }) {
            selectedEngine = matched
        } else if let first = list.first {
            selectedEngine = first
        }
        triggerTranslation()
    }

    private func selectEngine(_ engine: TranslationEngineChoice) {
        guard engine != selectedEngine else { return }
        selectedEngine = engine
        ReaderPreferencesStore.saveTranslationEngineID(engine.id)
        triggerTranslation()
    }

    private func selectLanguage(_ code: String) {
        guard code != targetLang else { return }
        targetLang = code
        ReaderPreferencesStore.saveTranslationTargetLang(code)
        if let server, server.account != nil,
           selectedEngine == .instanceDefault || { if case .instance = selectedEngine { return true }; return false }() {
            let modelID: String? = {
                if case .instance(let id, _, _) = selectedEngine { return id }
                return nil
            }()
            Task {
                _ = try? await server.saveTranslationPreferences(
                    InstanceTranslationPreferences(targetLang: code, channel: .init(kind: "ai", modelId: modelID))
                )
            }
        }
        triggerTranslation()
    }

    private func triggerTranslation() {
        errorMessage = nil
        translatedText = ""
        guard !sourceText.isEmpty else { return }
        switch selectedEngine {
        case .system:
            if ReaderTranslation.canTranslateInApp {
                translating = true
                systemTrigger += 1
            }
        case let .device(connectionID, modelID, _, _):
            Task {
                await runDeviceTranslation(connectionID: connectionID, modelID: modelID)
            }
        case .instanceDefault:
            Task {
                await runInstanceTranslation(modelID: nil)
            }
        case .instance(let modelID, _, _):
            Task {
                await runInstanceTranslation(modelID: modelID)
            }
        }
    }

    @available(iOS 18, *)
    private func runSystemTranslation(using session: TranslationSession) async {
        guard selectedEngine == .system, !sourceText.isEmpty else { return }
        translating = true
        errorMessage = nil
        defer { translating = false }
        do {
            let result = try await ReaderTranslation.translate(selection, using: session)
            translatedText = result.text
        } catch where error is CancellationError {
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    private func runDeviceTranslation(connectionID: UUID, modelID: UUID) async {
        translating = true
        errorMessage = nil
        defer { translating = false }
        do {
            let result = try await ReaderTranslation.translateWithDeviceAI(
                selection,
                connectionID: connectionID,
                modelID: modelID,
                targetLangLabel: targetLangLabel
            )
            translatedText = result.text
        } catch where error is CancellationError {
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    private func runInstanceTranslation(modelID: String?) async {
        translating = true
        errorMessage = nil
        defer { translating = false }
        do {
            let prefs = InstanceTranslationPreferences(
                targetLang: targetLang,
                channel: .init(kind: "ai", modelId: modelID)
            )
            let result = try await onTranslateInstance(prefs) { partial in
                translatedText = partial.text
            }
            translatedText = result.text
        } catch where error is CancellationError {
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}

private struct SystemTranslationInPlaceModifier: ViewModifier {
    let active: Bool
    let selection: ReaderAnchor
    let targetLang: String
    let trigger: Int
    @Binding var translating: Bool
    @Binding var translatedText: String
    @Binding var errorMessage: String?

    func body(content: Content) -> some View {
        if #available(iOS 18, *), active, trigger > 0 {
            content.translationTask(
                TranslationSession.Configuration(
                    source: nil,
                    target: Locale.Language(identifier: targetLang)
                )
            ) { session in
                translating = true
                errorMessage = nil
                defer { translating = false }
                do {
                    let result = try await ReaderTranslation.translate(selection, using: session)
                    translatedText = result.text
                } catch where error is CancellationError {
                } catch {
                    errorMessage = error.localizedDescription
                }
            }
            .id("\(targetLang):\(trigger)")
        } else {
            content
        }
    }
}

private struct SystemTranslationLegacyModifier: ViewModifier {
    @Binding var isPresented: Bool
    let text: String

    func body(content: Content) -> some View {
        if #available(iOS 17.4, *) {
            content.translationPresentation(isPresented: $isPresented, text: text)
        } else {
            content
        }
    }
}

#Preview("Unified Translation Sheet") {
    ZStack {
        ReaderAppearance.Palette.paper.swatchColor.ignoresSafeArea()
    }
    .sheet(isPresented: .constant(true)) {
        ReaderTranslationSheet(
            selection: ReaderAnchor(
                cfi: "epubcfi(/6/2!/4/2/1:0)",
                text: "The universe is a dark forest. Every civilization is an armed hunter stalking through the trees."
            ),
            server: nil,
            onTranslateInstance: { _, _ in
                InstanceTranslationUpdate(
                    selection: ReaderAnchor(cfi: "epubcfi(/6/2!/4/2/1:0)"),
                    text: "宇宙就是一座黑暗森林，每个文明都是带枪的猎人。"
                )
            }
        )
    }
}
