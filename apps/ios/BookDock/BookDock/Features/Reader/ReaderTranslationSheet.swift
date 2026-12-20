import SwiftUI
import Translation
import UIKit

enum TranslationEngineChoice: Hashable, Identifiable {
    case system
    case device(connectionID: UUID, modelID: UUID, destinationID: String, name: String, upstreamID: String? = nil, provider: String? = nil, connectionName: String? = nil)
    case instanceDefault
    case instance(modelID: String, destinationID: String, name: String, upstreamID: String? = nil, provider: String? = nil, connectionName: String? = nil)

    var id: String {
        switch self {
        case .system: return "system"
        case .device(_, let modelID, _, _, _, _, _): return "device:\(modelID.uuidString)"
        case .instanceDefault: return "instance:default"
        case .instance(let modelID, _, _, _, _, _): return "instance:\(modelID)"
        }
    }

    var label: String {
        switch self {
        case .system: return bookDockText("系统翻译")
        case .device(_, _, _, let name, _, _, _): return name
        case .instanceDefault: return bookDockText("默认 AI")
        case .instance(_, _, let name, _, _, _): return name
        }
    }

    var isInstance: Bool {
        switch self {
        case .instanceDefault, .instance: true
        case .device, .system: false
        }
    }

    var modelID: String? {
        if case let .instance(id, _, _, _, _, _) = self { return id }
        return nil
    }

    var brandModelID: String? {
        switch self {
        case let .device(_, _, _, _, upstreamID, _, _), let .instance(_, _, _, upstreamID, _, _):
            return upstreamID
        case .system, .instanceDefault:
            return nil
        }
    }

    var brandProvider: String? {
        switch self {
        case let .device(_, _, _, _, _, provider, connectionName), let .instance(_, _, _, _, provider, connectionName):
            return provider ?? connectionName
        case .system, .instanceDefault:
            return nil
        }
    }

    var groupName: String? {
        switch self {
        case let .device(_, _, _, _, _, _, connectionName), let .instance(_, _, _, _, _, connectionName):
            guard let trimmed = connectionName?.trimmingCharacters(in: .whitespacesAndNewlines), !trimmed.isEmpty else { return nil }
            return trimmed
        case .system, .instanceDefault:
            return nil
        }
    }
}

struct ReaderTranslationSheet: View {
    struct PreviewSeed {
        let engines: [TranslationEngineChoice]
        let selectedEngine: TranslationEngineChoice?
        var result = ""
        var error: String?
    }

    private struct Attempt {
        let id = UUID()
        let selection: ReaderAnchor
        let engine: TranslationEngineChoice
        let language: ReaderTranslation.Language
        let account: ServerAccount?

        var preferences: InstanceTranslationPreferences {
            InstanceTranslationPreferences(targetLang: language.rawValue, channel: .init(modelId: engine.modelID))
        }
    }

    let selection: ReaderAnchor
    let content: ReadingContent
    let server: BookDockServer?
    var preview: PreviewSeed? = nil

    @Environment(\.dismiss) private var dismiss
    @State private var engines: [TranslationEngineChoice]
    @State private var selectedEngine: TranslationEngineChoice?
    @State private var targetLang: ReaderTranslation.Language
    @State private var attempt: Attempt?
    @State private var loadedAccount: ServerAccount?
    @State private var loadingEngines: Bool
    @State private var loadGeneration = 0
    @State private var instanceStatusFailed = false
    @State private var preferenceWriteID: UUID?
    @State private var preferenceError: String?
    @State private var translating: Bool
    @State private var translatedText: String
    @State private var errorMessage: String?
    @State private var showSystemPopup = false
    @State private var copied = false
    @State private var copiedResetTask: Task<Void, Never>?

    init(selection: ReaderAnchor, content: ReadingContent, server: BookDockServer?, preview: PreviewSeed? = nil) {
        self.selection = selection
        self.content = content
        self.server = server
        self.preview = preview

        if let preview {
            _engines = State(initialValue: preview.engines)
            _selectedEngine = State(initialValue: preview.selectedEngine)
            _targetLang = State(initialValue: ReaderTranslation.Language(storedCode: ReaderPreferencesStore.loadTranslationTargetLang()) ?? .simplifiedChinese)
            _loadedAccount = State(initialValue: nil)
            _loadingEngines = State(initialValue: false)
            _translating = State(initialValue: false)
            _translatedText = State(initialValue: preview.result)
            _errorMessage = State(initialValue: preview.error)
            return
        }

        let savedID = ReaderPreferencesStore.loadTranslationEngineID()
        var initialLang = ReaderTranslation.Language(storedCode: ReaderPreferencesStore.loadTranslationTargetLang()) ?? .simplifiedChinese
        var list = Self.buildBaseEngines()
        var initialSelected = list.first(where: { $0.id == savedID })
        var initialAccount: ServerAccount? = nil

        if let server, let account = server.account, let cachedStatus = server.cachedAIStatus {
            let cachedPrefs = server.cachedTranslationPreferences
            list.append(contentsOf: Self.buildInstanceEngines(from: cachedStatus))
            initialAccount = account
            if initialSelected == nil, savedID.hasPrefix("instance:") {
                let preferredID: String
                if savedID == TranslationEngineChoice.instanceDefault.id, let modelID = cachedPrefs?.channel.modelId {
                    preferredID = "instance:\(modelID)"
                } else {
                    preferredID = savedID
                }
                if let preferred = list.first(where: { $0.id == preferredID }) {
                    initialSelected = preferred
                    if let targetCode = cachedPrefs?.targetLang,
                       let language = ReaderTranslation.Language(storedCode: targetCode) {
                        initialLang = language
                    }
                } else if cachedPrefs != nil, let fallback = list.first(where: { $0.isInstance }) ?? list.first {
                    initialSelected = fallback
                }
            }
        }

        _engines = State(initialValue: list)
        _selectedEngine = State(initialValue: initialSelected)
        _targetLang = State(initialValue: initialLang)
        _loadedAccount = State(initialValue: initialAccount)
        _loadingEngines = State(initialValue: initialSelected == nil)
        _translating = State(initialValue: initialSelected != nil && initialSelected != .system)
        _translatedText = State(initialValue: "")
        _errorMessage = State(initialValue: nil)
    }

    private static func buildBaseEngines() -> [TranslationEngineChoice] {
        var list: [TranslationEngineChoice] = ReaderTranslation.canPresentSystemTranslation ? [.system] : []
        if let deviceOptions = try? ReaderAI.shared.deviceOptions() {
            for option in deviceOptions {
                if case let .device(connectionID, destinationID, modelID, upstreamID) = option.destination {
                    list.append(.device(
                        connectionID: connectionID,
                        modelID: modelID,
                        destinationID: destinationID,
                        name: option.name,
                        upstreamID: upstreamID,
                        provider: option.connectionName,
                        connectionName: option.connectionName
                    ))
                }
            }
        }
        return list
    }

    private static func buildInstanceEngines(from status: InstanceAIStatus) -> [TranslationEngineChoice] {
        status.models.compactMap { model in
            guard model.enabled, model.capabilities?.embedding != true,
                  let destinationID = model.destinationId, destinationID.count == 64 else { return nil }
            return .instance(
                modelID: model.id,
                destinationID: destinationID,
                name: model.name,
                upstreamID: model.upstreamModelId,
                provider: model.provider,
                connectionName: model.connectionName
            )
        }
    }

    private var sourceText: String {
        selection.text?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
    }

    private var usesSystemPopup: Bool {
        selectedEngine == .system && ReaderTranslation.canPresentSystemTranslation && !ReaderTranslation.canTranslateInApp
    }

    private var networkAttempt: Attempt? {
        guard let attempt, attempt.engine != .system else { return nil }
        return attempt
    }

    var body: some View {
        let request = networkAttempt
        NavigationStack {
            VStack(spacing: 0) {
                translationCard
                    .padding(.horizontal, 16)
                    .padding(.top, 4)
                    .padding(.bottom, 18)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .ignoresSafeArea(.container, edges: .bottom)
            .background(Color(.systemGroupedBackground).ignoresSafeArea())
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    enginePickerMenu
                }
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
        .background {
            if #available(iOS 18, *), let attempt, attempt.engine == .system {
                Color.clear
                    .translationTask(.init(source: nil, target: Locale.Language(identifier: attempt.language.rawValue))) { session in
                        await runSystemTranslation(attempt, using: session)
                    }
                    .id(attempt.id)
            }
        }
        .modifier(SystemTranslationLegacyModifier(isPresented: $showSystemPopup, text: sourceText))
        .task(id: loadGeneration) { await loadEnginesAndTranslate() }
        .task(id: request?.id) {
            if let request { await runNetworkTranslation(request) }
        }
        .onChange(of: selection) { _, _ in triggerTranslation() }
        .onDisappear {
            cancelTranslation()
            copiedResetTask?.cancel()
            preferenceWriteID = nil
        }
    }

    private var groupedAIEngines: [(group: String?, items: [TranslationEngineChoice])] {
        let aiEngines = engines.filter { $0 != .system }
        var order: [String] = []
        var map: [String: [TranslationEngineChoice]] = [:]
        var ungrouped: [TranslationEngineChoice] = []
        for engine in aiEngines {
            if let group = engine.groupName {
                if map[group] == nil { order.append(group) }
                map[group, default: []].append(engine)
            } else {
                ungrouped.append(engine)
            }
        }
        var result: [(group: String?, items: [TranslationEngineChoice])] = order.compactMap { name in
            guard let items = map[name], !items.isEmpty else { return nil }
            return (name, items)
        }
        if !ungrouped.isEmpty {
            result.append((nil, ungrouped))
        }
        return result
    }

    private var enginePickerMenu: some View {
        Menu {
            if engines.contains(.system) {
                Button {
                    selectEngine(.system)
                } label: {
                    if selectedEngine == .system {
                        Label(TranslationEngineChoice.system.label, systemImage: "checkmark")
                    } else {
                        Text(TranslationEngineChoice.system.label)
                    }
                }
            }

            let groups = groupedAIEngines
            ForEach(Array(groups.enumerated()), id: \.offset) { _, entry in
                if let title = entry.group, groups.count > 1 {
                    Section(title) {
                        ForEach(entry.items) { engine in
                            engineMenuButton(engine)
                        }
                    }
                } else {
                    Section {
                        ForEach(entry.items) { engine in
                            engineMenuButton(engine)
                        }
                    }
                }
            }
        } label: {
            toolbarEngineLabel
        }
        .disabled(engines.isEmpty)
        .accessibilityLabel(bookDockText("翻译引擎"))
    }

    private func engineMenuButton(_ engine: TranslationEngineChoice) -> some View {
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

    @ViewBuilder
    private var toolbarEngineLabel: some View {
        let content = HStack(spacing: 6) {
            if let selectedEngine {
                if selectedEngine == .system {
                    Image(systemName: "character.bubble")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                } else {
                    AIBrandIcon(
                        name: selectedEngine.label,
                        modelID: selectedEngine.brandModelID,
                        provider: selectedEngine.brandProvider,
                        size: 18
                    )
                }
            }
            Text(selectedEngine?.label ?? bookDockText("选择翻译来源"))
                .font(.subheadline.weight(.semibold))
                .lineLimit(1)
            Image(systemName: "chevron.up.chevron.down")
                .font(.caption2.weight(.semibold))
                .foregroundStyle(.secondary)
        }
        .foregroundStyle(.primary)

        if #available(iOS 26.0, *) {
            content
        } else {
            content
                .padding(.horizontal, 10)
                .frame(height: 30)
                .background(Color(.tertiarySystemFill), in: Capsule())
        }
    }

    private var translationCard: some View {
        VStack(spacing: 0) {
            translationCardBody
                .frame(maxWidth: .infinity, maxHeight: .infinity)

            if let preferenceError {
                Divider()
                HStack(spacing: 8) {
                    Text(preferenceError)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                    Spacer(minLength: 4)
                    Button(bookDockText("重试"), action: saveInstancePreferences)
                        .font(.footnote.weight(.medium))
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 8)
            }

            if !usesSystemPopup {
                Divider()
                translationCardFooter
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    @ViewBuilder
    private var translationCardBody: some View {
        if selectedEngine == nil && loadingEngines {
            HStack(spacing: 10) {
                ProgressView()
                Text(bookDockText("正在加载翻译来源…"))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if selectedEngine == nil && errorMessage == nil {
            VStack(spacing: 10) {
                Text(instanceStatusFailed ? bookDockText("无法读取实例翻译来源。") : bookDockText("所选翻译来源暂不可用。"))
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                if !engines.isEmpty {
                    Text(bookDockText("请选择一个可用的翻译来源。"))
                        .foregroundStyle(.secondary)
                } else if !ReaderTranslation.canPresentSystemTranslation {
                    Text(bookDockText("需要 iOS 17.4 或更高版本以使用系统翻译"))
                        .foregroundStyle(.secondary)
                }
                if instanceStatusFailed {
                    Button(bookDockText("重新加载翻译来源")) { loadGeneration += 1 }
                        .buttonStyle(.bordered)
                }
            }
            .font(.subheadline)
            .padding(20)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if selectedEngine == .system && !ReaderTranslation.canTranslateInApp {
            if ReaderTranslation.canPresentSystemTranslation {
                Button {
                    showSystemPopup = true
                } label: {
                    Label(bookDockText("打开系统翻译"), systemImage: "character.bubble")
                }
                .font(.subheadline.weight(.medium))
                .buttonStyle(.bordered)
                .disabled(sourceText.isEmpty)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                Text(bookDockText("需要 iOS 17.4 或更高版本以使用系统翻译"))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .padding(20)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        } else if !translatedText.isEmpty {
            ScrollView {
                VStack(alignment: .leading, spacing: 10) {
                    Text(translatedText)
                        .font(.body)
                        .foregroundStyle(.primary)
                        .textSelection(.enabled)
                        .frame(maxWidth: .infinity, alignment: .leading)

                    if translating {
                        HStack(spacing: 8) {
                            ProgressView()
                                .controlSize(.small)
                            Text(bookDockText("正在翻译…"))
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        }
                    } else if let errorMessage {
                        Text(errorMessage)
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                        translationRecoveryActions
                    }
                }
                .padding(16)
            }
        } else if translating {
            HStack(spacing: 10) {
                ProgressView()
                Text(bookDockText("正在翻译…"))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if let errorMessage {
            VStack(spacing: 12) {
                Text(errorMessage)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                translationRecoveryActions
            }
            .padding(20)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else {
            Button(bookDockText("开始翻译"), action: triggerTranslation)
                .font(.subheadline.weight(.medium))
                .buttonStyle(.bordered)
                .disabled(selectedEngine == nil)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }

    private var translationRecoveryActions: some View {
        HStack(spacing: 10) {
            Button(bookDockText("重试"), action: triggerTranslation)
            if selectedEngine?.isInstance == true {
                Button(bookDockText("重新加载翻译来源")) { loadGeneration += 1 }
                    .disabled(loadingEngines)
            }
        }
        .buttonStyle(.bordered)
        .font(.subheadline)
    }

    private var translationCardFooter: some View {
        HStack(spacing: 8) {
            Menu {
                ForEach(ReaderTranslation.Language.allCases) { option in
                    Button {
                        selectLanguage(option)
                    } label: {
                        if option == targetLang {
                            Label(option.label, systemImage: "checkmark")
                        } else {
                            Text(option.label)
                        }
                    }
                }
            } label: {
                HStack(spacing: 4) {
                    Text(targetLang.label)
                        .font(.footnote.weight(.medium))
                        .lineLimit(1)
                    Image(systemName: "chevron.up.chevron.down")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.secondary)
                }
                .foregroundStyle(.primary)
                .padding(.horizontal, 10)
                .frame(height: 30)
                .background(Color(.tertiarySystemFill), in: Capsule())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(bookDockText("目标语言"))

            Spacer(minLength: 8)

            if translating {
                Button(action: cancelTranslation) {
                    Label(bookDockText("停止"), systemImage: "stop.fill")
                        .font(.footnote.weight(.medium))
                        .foregroundStyle(.primary)
                        .padding(.horizontal, 10)
                        .frame(height: 30)
                        .background(Color(.tertiarySystemFill), in: Capsule())
                }
                .buttonStyle(.plain)
            } else {
                if !translatedText.isEmpty {
                    Button {
                        copyTranslation()
                    } label: {
                        Image(systemName: copied ? "checkmark" : "doc.on.doc")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(copied ? Color.accentColor : .primary)
                            .frame(width: 32, height: 30)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(bookDockText("复制译文"))
                }

                if selectedEngine != nil {
                    Button(action: triggerTranslation) {
                        Image(systemName: "arrow.clockwise")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.primary)
                            .frame(width: 32, height: 30)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(bookDockText("重新翻译"))
                }
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
    }

    private func copyTranslation() {
        UIPasteboard.general.string = translatedText
        copied = true
        copiedResetTask?.cancel()
        copiedResetTask = Task {
            try? await Task.sleep(for: .seconds(1.5))
            if !Task.isCancelled {
                copied = false
            }
        }
    }

    private func loadEnginesAndTranslate() async {
        if let preview {
            engines = preview.engines
            selectedEngine = preview.selectedEngine
            translatedText = preview.result
            errorMessage = preview.error
            loadingEngines = false
            return
        }

        if selectedEngine == nil {
            loadingEngines = true
        }
        defer { if !Task.isCancelled { loadingEngines = false } }
        let savedID = ReaderPreferencesStore.loadTranslationEngineID()
        let baseList = Self.buildBaseEngines()
        if engines.isEmpty {
            engines = baseList
        }
        if selectedEngine == nil, let local = baseList.first(where: { $0.id == savedID }) {
            selectedEngine = local
        }
        if selectedEngine != nil, attempt == nil {
            triggerTranslation()
        }

        guard let server, let account = server.account else { return }
        if let cachedStatus = server.cachedAIStatus {
            applyInstanceTranslationOptions(
                status: cachedStatus,
                preferences: server.cachedTranslationPreferences,
                baseList: baseList,
                savedID: savedID,
                account: account
            )
        }

        async let statusTask = server.readerAIStatus(force: false)
        async let preferencesTask = server.translationPreferences()
        let status = try? await statusTask
        guard !Task.isCancelled, server.account == account else { return }
        instanceStatusFailed = status == nil
        guard let status else { return }
        let preferences = try? await preferencesTask
        guard !Task.isCancelled, server.account == account else { return }
        instanceStatusFailed = preferences == nil && savedID.hasPrefix("instance:")
        applyInstanceTranslationOptions(
            status: status,
            preferences: preferences,
            baseList: baseList,
            savedID: savedID,
            account: account
        )
    }

    private func applyInstanceTranslationOptions(
        status: InstanceAIStatus,
        preferences: InstanceTranslationPreferences?,
        baseList: [TranslationEngineChoice],
        savedID: String,
        account: ServerAccount
    ) {
        let list = baseList + Self.buildInstanceEngines(from: status)
        loadedAccount = account
        engines = list

        if let selectedEngine, selectedEngine.isInstance, !list.contains(selectedEngine) {
            self.selectedEngine = nil
            errorMessage = nil
            translatedText = ""
            cancelTranslation()
            return
        }
        if selectedEngine == nil, savedID.hasPrefix("instance:") {
            let preferredID: String
            if savedID == TranslationEngineChoice.instanceDefault.id, let modelID = preferences?.channel.modelId {
                preferredID = "instance:\(modelID)"
            } else {
                preferredID = savedID
            }
            if let preferred = list.first(where: { $0.id == preferredID }) {
                selectedEngine = preferred
                if let targetCode = preferences?.targetLang,
                   let language = ReaderTranslation.Language(storedCode: targetCode) {
                    targetLang = language
                }
                triggerTranslation()
            } else if preferences != nil, let fallback = list.first(where: { $0.isInstance }) ?? list.first {
                selectedEngine = fallback
                triggerTranslation()
            }
        }
    }

    private func selectEngine(_ engine: TranslationEngineChoice) {
        guard engine != selectedEngine else { return }
        selectedEngine = engine
        if preview == nil {
            ReaderPreferencesStore.saveTranslationEngineID(engine.id)
            saveInstancePreferences()
        }
        triggerTranslation()
    }

    private func selectLanguage(_ language: ReaderTranslation.Language) {
        guard language != targetLang else { return }
        targetLang = language
        if preview == nil {
            ReaderPreferencesStore.saveTranslationTargetLang(language.rawValue)
            saveInstancePreferences()
        }
        triggerTranslation()
    }

    private func saveInstancePreferences() {
        let writeID = UUID()
        preferenceWriteID = writeID
        preferenceError = nil
        guard preview == nil, let engine = selectedEngine, engine.isInstance,
              let server, let account = loadedAccount, server.account == account else { return }

        let preferences = InstanceTranslationPreferences(targetLang: targetLang.rawValue, channel: .init(modelId: engine.modelID))
        Task {
            do {
                _ = try await server.saveTranslationPreferences(preferences, for: account)
                if preferenceWriteID == writeID, selectedEngine == engine,
                   ReaderPreferencesStore.loadTranslationEngineID() == engine.id {
                    ReaderPreferencesStore.saveTranslationEngineID(TranslationEngineChoice.instanceDefault.id)
                }
            } catch where error is CancellationError {
            } catch {
                guard preferenceWriteID == writeID, server.account == account else { return }
                preferenceError = bookDockText("未能保存实例翻译设置。")
            }
        }
    }

    private func triggerTranslation() {
        guard preview == nil else { return }
        cancelTranslation()
        copiedResetTask?.cancel()
        copied = false
        translatedText = ""
        errorMessage = nil
        guard let engine = selectedEngine, !usesSystemPopup else { return }
        do {
            _ = try ReaderTranslation.text(for: selection)
            let account = engine.isInstance ? loadedAccount : nil
            if engine.isInstance, account == nil || server?.account != account {
                throw ReaderServiceError.unavailable
            }
            attempt = Attempt(selection: selection, engine: engine, language: targetLang, account: account)
            translating = true
        } catch {
            errorMessage = ReaderTranslation.errorMessage(error)
        }
    }

    private func cancelTranslation() {
        attempt = nil
        translating = false
    }

    private func acceptsResult(for request: Attempt) -> Bool {
        !Task.isCancelled && attempt?.id == request.id && request.selection == selection
            && (request.account == nil || request.account == server?.account)
    }

    @available(iOS 18, *)
    private func runSystemTranslation(_ request: Attempt, using session: TranslationSession) async {
        guard acceptsResult(for: request) else { return }
        defer { finish(request) }
        do {
            let update = try await ReaderTranslation.translate(request.selection, using: session)
            if acceptsResult(for: request) { translatedText = update.text }
        } catch where error is CancellationError {
        } catch {
            if acceptsResult(for: request) { errorMessage = ReaderTranslation.errorMessage(error) }
        }
    }

    private func runNetworkTranslation(_ request: Attempt) async {
        guard acceptsResult(for: request) else { return }
        defer { finish(request) }
        do {
            let response: String
            switch request.engine {
            case let .device(connectionID, modelID, destinationID, _, _, _, _):
                let update = try await ReaderTranslation.translateWithDeviceAI(
                    request.selection, connectionID: connectionID, modelID: modelID,
                    destinationID: destinationID, targetLangLabel: request.language.label
                )
                response = update.text
            case .instanceDefault, .instance:
                guard let server, let account = request.account else { throw ReaderServiceError.unavailable }
                let destinationID: String?
                if case let .instance(_, destination, _, _, _, _) = request.engine { destinationID = destination }
                else { destinationID = nil }
                response = try await server.translate(
                    request.selection, content: content, preferences: request.preferences,
                    account: account, destinationID: destinationID
                ) { update in
                    if acceptsResult(for: request), update.selection == request.selection {
                        translatedText = update.text
                    }
                }
            case .system:
                return
            }
            if acceptsResult(for: request) { translatedText = response }
        } catch where error is CancellationError {
        } catch {
            if acceptsResult(for: request) { errorMessage = ReaderTranslation.errorMessage(error) }
        }
    }

    private func finish(_ request: Attempt) {
        guard attempt?.id == request.id else { return }
        translating = false
        if let account = request.account, server?.account != account {
            translatedText = ""
            errorMessage = bookDockText("所选翻译来源暂不可用。")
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
    ReaderTranslationSheet(
        selection: ReaderAnchor(cfi: "epubcfi(/6/2!/4/2/1:0)", text: "The universe is a dark forest."),
        content: .device(bookID: UUID(), revisionID: "preview"),
        server: nil,
        preview: .init(
            engines: [.system, .instanceDefault],
            selectedEngine: .system,
            result: "宇宙就是一座黑暗森林。"
        )
    )
}

#Preview("Translation - Instance Unavailable") {
    ReaderTranslationSheet(
        selection: ReaderAnchor(cfi: "epubcfi(/6/2!/4/2/1:0)", text: "The universe is a dark forest."),
        content: .device(bookID: UUID(), revisionID: "preview"),
        server: nil,
        preview: .init(
            engines: [.system, .instanceDefault],
            selectedEngine: .instanceDefault,
            error: "所选翻译来源暂不可用。"
        )
    )
}
