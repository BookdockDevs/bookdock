import SwiftUI

struct TTSSettingsPreviewState {
    var isSignedIn = false
    var isOwner = false
    var serverServices: [InstanceSpeechService] = []
    var deviceServices: [DeviceTTSService] = []
    var loadError: String? = nil
    var awaitingLoad = false
}

struct TTSSettingsView: View {
    private enum EditorTarget: Identifiable {
        case create(TTSProviderPreset)
        case editServer(InstanceSpeechService)
        case editDevice(DeviceTTSService)

        var id: String {
            switch self {
            case .create(let preset): return "create:\(preset.id)"
            case .editServer(let service): return "server:\(service.id)"
            case .editDevice(let service): return "device:\(service.id.uuidString)"
            }
        }
    }

    private enum PendingDelete: Identifiable {
        case server(InstanceSpeechService)
        case device(DeviceTTSService)

        var id: String {
            switch self {
            case .server(let service): return "server:\(service.id)"
            case .device(let service): return "device:\(service.id.uuidString)"
            }
        }

        var name: String {
            switch self {
            case .server(let service): return service.name
            case .device(let service): return service.name
            }
        }
    }

    let server: BookDockServer?
    private let previewState: TTSSettingsPreviewState?
    private let account: ServerAccount?
    var onChanged: (() -> Void)? = nil

    @State private var serverServices: [InstanceSpeechService]?
    @State private var deviceServices: [DeviceTTSService] = []
    @State private var providerPresets: [TTSProviderPreset] = TTSProviderPreset.catalog
    @State private var localLoaded = false
    @State private var loading = false
    @State private var busy = false
    @State private var cloudLoadError: String?
    @State private var errorMessage: String?
    @Environment(\.showBookDockToast) private var showToast
    @State private var statusMessage: String?
    @State private var pendingToggleIDs: Set<String> = []
    @State private var editMode: EditMode = .inactive
    @State private var showProviderPicker = false
    @State private var editorTarget: EditorTarget?
    @State private var viewingSharedService: InstanceSpeechService?
    @State private var pendingDelete: PendingDelete?

    init(server: BookDockServer?, previewState: TTSSettingsPreviewState? = nil, onChanged: (() -> Void)? = nil) {
        self.server = server
        self.previewState = previewState
        self.account = server?.account
        self.onChanged = onChanged
        _serverServices = State(initialValue: server?.cachedSpeechServices)
        if let previewState {
            _deviceServices = State(initialValue: previewState.deviceServices)
            _localLoaded = State(initialValue: !previewState.awaitingLoad)
            _cloudLoadError = State(initialValue: previewState.loadError)
            if !previewState.awaitingLoad {
                _serverServices = State(initialValue: previewState.serverServices)
            }
        }
    }

    private var isLoggedIn: Bool {
        previewState?.isSignedIn ?? (account != nil && server?.account == account)
    }

    private var isOwner: Bool {
        previewState?.isOwner ?? (server?.accountInfo?.role == "owner")
    }

    private var resolvedServerServices: [InstanceSpeechService] {
        if let serverServices { return serverServices }
        if previewState == nil, isLoggedIn, let cached = server?.cachedSpeechServices {
            return cached
        }
        return []
    }

    private var hasCloudSnapshot: Bool {
        !isLoggedIn || serverServices != nil || (previewState == nil && server?.cachedSpeechServices != nil)
    }

    private var isEmptyLoaded: Bool {
        localLoaded && hasCloudSnapshot && cloudLoadError == nil
            && resolvedServerServices.isEmpty && deviceServices.isEmpty
    }

    private var canReorder: Bool {
        resolvedServerServices.count > 1 || deviceServices.count > 1
    }

    var body: some View {
        List {
            if let cloudLoadError, resolvedServerServices.isEmpty && deviceServices.isEmpty {
                Section {
                    HStack(spacing: 10) {
                        Image(systemName: "exclamationmark.triangle")
                            .foregroundStyle(.secondary)
                        Text(cloudLoadError)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    Button(bookDockText("重试")) {
                        Task { await reload(force: true) }
                    }
                }
            }

            if isEmptyLoaded {
                Section {
                    ContentUnavailableView {
                        Label(bookDockText("暂无朗读服务"), systemImage: "speaker.wave.2")
                    } description: {
                        Text(bookDockText("添加第三方朗读服务后，可在阅读器中切换使用。"))
                    } actions: {
                        Button(bookDockText("添加朗读服务")) {
                            showProviderPicker = true
                        }
                        .buttonStyle(.borderedProminent)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 12)
                }
            } else {
                servicesSection
            }
        }
        .listStyle(.insetGrouped)
        .environment(\.editMode, $editMode)
        .navigationTitle(bookDockText("朗读"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if busy || loading {
                    ProgressView()
                }
                if canReorder {
                    EditButton()
                        .disabled(busy)
                }
                Button {
                    showProviderPicker = true
                } label: {
                    Image(systemName: "plus")
                }
                .disabled(busy)
                .accessibilityLabel(bookDockText("添加朗读服务"))
            }
        }
        .task {
            guard previewState == nil else { return }
            await reload(force: false)
        }
        .task {
            guard previewState == nil, isLoggedIn, let server,
                  let remoteProviders = try? await server.speechProviders(), !remoteProviders.isEmpty else { return }
            providerPresets = remoteProviders.map { remote in
                let canonical = TTSProviderPreset.canonicalProvider(remote.id)
                let fallback = TTSProviderPreset.preset(for: canonical)
                return TTSProviderPreset(
                    id: canonical,
                    name: remote.name ?? fallback?.name ?? canonical,
                    defaultBaseURL: remote.defaultBaseUrl ?? fallback?.defaultBaseURL,
                    defaultModel: remote.defaultModel ?? fallback?.defaultModel,
                    defaultVoicePlaceholder: fallback?.defaultVoicePlaceholder ?? ""
                )
            }
        }
        .refreshable {
            guard previewState == nil else { return }
            await reload(force: true, userInitiated: true)
        }
        .sheet(isPresented: $showProviderPicker) {
            TTSProviderPickerSheet(presets: providerPresets) { preset in
                showProviderPicker = false
                editorTarget = .create(preset)
            }
        }
        .sheet(item: $editorTarget) { target in
            TTSServiceEditorSheet(
                mode: editorMode(for: target),
                presets: providerPresets,
                canSaveToServer: isLoggedIn,
                isOwner: isOwner,
                server: server,
                onDismiss: { editorTarget = nil },
                onSaved: {
                    await reload(force: true)
                    onChanged?()
                }
            )
        }
        .confirmationDialog(
            bookDockText("删除朗读服务？"),
            isPresented: Binding(get: { pendingDelete != nil }, set: { if !$0 { pendingDelete = nil } }),
            titleVisibility: .visible,
            presenting: pendingDelete
        ) { target in
            Button(bookDockText("删除"), role: .destructive) {
                confirmDelete(target)
            }
            Button(bookDockText("取消"), role: .cancel) {}
        } message: { target in
            Text(target.name)
        }
        .alert(
            bookDockText("书坞"),
            isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })
        ) {
            Button(bookDockText("好"), role: .cancel) { errorMessage = nil }
        } message: {
            Text(errorMessage ?? "")
        }
        .sheet(item: $viewingSharedService) { service in
            TTSServiceReadOnlySheet(service: service)
        }
        .alert(
            bookDockText("书坞"),
            isPresented: Binding(get: { statusMessage != nil }, set: { if !$0 { statusMessage = nil } })
        ) {
            Button(bookDockText("好"), role: .cancel) { statusMessage = nil }
        } message: {
            Text(statusMessage ?? "")
        }
    }

    @ViewBuilder
    private var servicesSection: some View {
        Section {
            if isLoggedIn && !hasCloudSnapshot && cloudLoadError == nil {
                DelayedLoadingView(active: true) {
                    ProgressView()
                        .frame(maxWidth: .infinity, alignment: .center)
                }
            } else {
                if isLoggedIn {
                    ForEach(resolvedServerServices) { service in
                        serverServiceRow(service)
                    }
                    .onMove(perform: moveServerServices)
                }

                ForEach(deviceServices) { service in
                    deviceServiceRow(service)
                }
                .onMove(perform: moveDeviceServices)
            }
        }
    }

    private func serverServiceRow(_ service: InstanceSpeechService) -> some View {
        let toggleKey = "server:\(service.id)"
        let toggling = pendingToggleIDs.contains(toggleKey)
        return HStack(spacing: 12) {
            Button {
                if service.mine {
                    editorTarget = .editServer(service)
                } else {
                    viewingSharedService = service
                }
            } label: {
                serviceRowLabel(
                    name: service.name,
                    provider: service.provider,
                    model: service.model,
                    badge: (!service.mine || service.availability == "instance") ? bookDockText("共享") : nil,
                    enabled: service.enabled
                )
            }
            .buttonStyle(.plain)
            .allowsHitTesting(!editMode.isEditing)

            if !editMode.isEditing {
                Toggle("", isOn: Binding(
                    get: { service.enabled },
                    set: { next in toggleServerService(service, enabled: next) }
                ))
                .labelsHidden()
                .tint(nil as Color?)
                .disabled(busy || toggling)
            }
        }
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            if service.mine {
                Button(bookDockText("删除"), role: .destructive) {
                    pendingDelete = .server(service)
                }
            }
        }
    }

    private func deviceServiceRow(_ service: DeviceTTSService) -> some View {
        HStack(spacing: 12) {
            Button {
                editorTarget = .editDevice(service)
            } label: {
                serviceRowLabel(
                    name: service.name,
                    provider: service.canonicalProvider,
                    model: service.model,
                    badge: isLoggedIn ? bookDockText("仅本机") : nil,
                    enabled: service.enabled
                )
            }
            .buttonStyle(.plain)
            .allowsHitTesting(!editMode.isEditing)

            if !editMode.isEditing {
                Toggle("", isOn: Binding(
                    get: { service.enabled },
                    set: { next in toggleDeviceService(service, enabled: next) }
                ))
                .labelsHidden()
                .tint(nil as Color?)
                .disabled(busy)
            }
        }
        .swipeActions(edge: .leading, allowsFullSwipe: false) {
            if isLoggedIn {
                Button {
                    uploadDeviceService(service)
                } label: {
                    Label(bookDockText("上传到服务器"), systemImage: "icloud.and.arrow.up")
                }
                .tint(.blue)
            }
        }
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            Button(bookDockText("删除"), role: .destructive) {
                pendingDelete = .device(service)
            }
        }
    }

    private func serviceRowLabel(name: String, provider: String, model: String?, badge: String?, enabled: Bool) -> some View {
        HStack(spacing: 12) {
            AIBrandIcon(name: name, provider: provider, size: 32)
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Text(name)
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                    if let badge {
                        Text(badge)
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(Color(.tertiarySystemFill), in: Capsule())
                    }
                }
                let subtitle = (model?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false)
                    ? model!
                    : TTSProviderPreset.displayName(for: provider)
                Text(subtitle)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .opacity(enabled ? 1 : 0.55)
        .contentShape(Rectangle())
    }

    private func editorMode(for target: EditorTarget) -> TTSServiceEditorSheet.Mode {
        switch target {
        case .create(let preset): return .create(preset)
        case .editServer(let service): return .editServer(service)
        case .editDevice(let service): return .editDevice(service)
        }
    }

    private func reload(force: Bool, userInitiated: Bool = false) async {
        deviceServices = DeviceTTSStore.shared.standaloneServices()
        localLoaded = true
        guard isLoggedIn, let server, let account = server.account else {
            cloudLoadError = nil
            return
        }
        if !force, serverServices == nil, let cached = server.cachedSpeechServices {
            serverServices = cached
        }
        loading = true
        defer { loading = false }
        do {
            let fetched = try await server.speechServices(force: force)
            guard !Task.isCancelled, server.account == account else { return }
            serverServices = fetched
            cloudLoadError = nil
            await DeviceTTSStore.shared.syncPersonalServices(services: fetched, account: account, server: server)
        } catch {
            guard !Task.isCancelled, !(error is CancellationError) else { return }
            if resolvedServerServices.isEmpty {
                cloudLoadError = BookDockServer.userFacingMessage(for: error)
            }
            if userInitiated, !(resolvedServerServices.isEmpty && deviceServices.isEmpty) {
                showToast.error(error)
            }
        }
    }

    private func toggleServerService(_ service: InstanceSpeechService, enabled: Bool) {
        guard let server else { return }
        let key = "server:\(service.id)"
        guard !pendingToggleIDs.contains(key) else { return }
        pendingToggleIDs.insert(key)
        Task {
            defer { pendingToggleIDs.remove(key) }
            do {
                let updated: InstanceSpeechService = try await server.manageReaderService(
                    .speechServices,
                    method: "PUT",
                    path: [service.id],
                    body: ["enabled": enabled]
                )
                if var current = serverServices, let index = current.firstIndex(where: { $0.id == updated.id }) {
                    current[index] = updated
                    serverServices = current
                }
                await reload(force: true)
                onChanged?()
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }

    private func toggleDeviceService(_ service: DeviceTTSService, enabled: Bool) {
        do {
            try DeviceTTSStore.shared.setEnabled(service.id, enabled: enabled)
            deviceServices = DeviceTTSStore.shared.standaloneServices()
            onChanged?()
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    private func moveServerServices(from source: IndexSet, to destination: Int) {
        guard let server else { return }
        let previous = resolvedServerServices
        var ordered = previous
        ordered.move(fromOffsets: source, toOffset: destination)
        serverServices = ordered
        let ids = ordered.map(\.id)
        runBusy {
            do {
                let updated = try await server.reorderSpeechServices(ids)
                serverServices = updated
                onChanged?()
            } catch {
                serverServices = previous
                throw error
            }
        }
    }

    private func moveDeviceServices(from source: IndexSet, to destination: Int) {
        var ordered = deviceServices
        ordered.move(fromOffsets: source, toOffset: destination)
        deviceServices = ordered
        do {
            try DeviceTTSStore.shared.reorderStandaloneServices(ordered.map(\.id))
            onChanged?()
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    private func confirmDelete(_ target: PendingDelete) {
        runBusy {
            switch target {
            case .server(let service):
                guard let server else { throw ServerError.status(401) }
                let _: ServiceJSON? = try await server.manageReaderService(
                    .speechServices,
                    method: "DELETE",
                    path: [service.id]
                )
                await reload(force: true)
            case .device(let service):
                try DeviceTTSStore.shared.deleteService(service.id)
                deviceServices = DeviceTTSStore.shared.standaloneServices()
            }
            onChanged?()
        }
    }

    private func uploadDeviceService(_ service: DeviceTTSService) {
        guard let server else { return }
        runBusy {
            let secrets = try DeviceTTSStore.shared.loadSecrets(for: service)
            var body: [String: Any] = [
                "name": service.name,
                "provider": service.canonicalProvider,
                "secrets": secrets,
            ]
            if let baseUrl = service.baseUrl, !baseUrl.isEmpty { body["baseUrl"] = baseUrl }
            if let model = service.model, !model.isEmpty { body["model"] = model }
            if let defaultVoice = service.defaultVoice, !defaultVoice.isEmpty { body["defaultVoice"] = defaultVoice }
            if !service.options.isEmpty {
                body["options"] = service.options.mapValues(\.jsonValue)
            }
            let _: InstanceSpeechService = try await server.manageReaderService(
                .speechServices,
                method: "POST",
                body: body
            )
            try DeviceTTSStore.shared.deleteService(service.id)
            await reload(force: true)
            statusMessage = bookDockText("已上传到服务器。")
            onChanged?()
        }
    }

    private func runBusy(_ work: @escaping () async throws -> Void) {
        guard !busy else { return }
        busy = true
        Task {
            defer { busy = false }
            do {
                try await work()
            } catch {
                if !(error is CancellationError) {
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
            }
        }
    }
}

// MARK: - Provider Picker Sheet

private struct TTSProviderPickerSheet: View {
    let presets: [TTSProviderPreset]
    let onSelect: (TTSProviderPreset) -> Void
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
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }
            .navigationTitle(bookDockText("选择朗读服务"))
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

// MARK: - Create / Edit Service Sheet

private struct TTSServiceEditorSheet: View {
    enum Mode {
        case create(TTSProviderPreset)
        case editServer(InstanceSpeechService)
        case editDevice(DeviceTTSService)
    }

    let mode: Mode
    let presets: [TTSProviderPreset]
    let canSaveToServer: Bool
    let isOwner: Bool
    let server: BookDockServer?
    let onDismiss: () -> Void
    let onSaved: () async -> Void

    @State private var selectedProviderID: String
    @State private var saveToServer: Bool
    @State private var name: String
    @State private var baseUrl: String
    @State private var model: String
    @State private var defaultVoice: String
    @State private var azureRegion: String
    @State private var openAIInstructions: String
    @State private var volcengineResourceID: String
    @State private var apiKey = ""
    @State private var aliyunAppKey = ""
    @State private var aliyunAccessKeyID = ""
    @State private var aliyunAccessKeySecret = ""
    @State private var availability: String
    @State private var saving = false
    @State private var testing = false
    @State private var testFeedback: (ok: Bool, message: String)?
    @State private var errorMessage: String?
    @Environment(\.showBookDockToast) private var showToast

    init(
        mode: Mode,
        presets: [TTSProviderPreset],
        canSaveToServer: Bool,
        isOwner: Bool,
        server: BookDockServer?,
        onDismiss: @escaping () -> Void,
        onSaved: @escaping () async -> Void
    ) {
        self.mode = mode
        self.presets = presets
        self.canSaveToServer = canSaveToServer
        self.isOwner = isOwner
        self.server = server
        self.onDismiss = onDismiss
        self.onSaved = onSaved

        switch mode {
        case .create(let preset):
            _selectedProviderID = State(initialValue: preset.id)
            _saveToServer = State(initialValue: canSaveToServer)
            _name = State(initialValue: preset.name)
            _baseUrl = State(initialValue: preset.defaultBaseURL ?? "")
            _model = State(initialValue: preset.defaultModel ?? "")
            _defaultVoice = State(initialValue: "")
            _azureRegion = State(initialValue: preset.id == "azure" ? "global" : "")
            _openAIInstructions = State(initialValue: "")
            _volcengineResourceID = State(initialValue: preset.id == "volcengine" ? "seed-tts-2.0" : "")
            _availability = State(initialValue: "user")
        case .editServer(let service):
            let canonical = TTSProviderPreset.canonicalProvider(service.provider)
            let fallback = TTSProviderPreset.preset(for: canonical)
            _selectedProviderID = State(initialValue: canonical)
            _saveToServer = State(initialValue: true)
            _name = State(initialValue: service.name)
            _baseUrl = State(initialValue: service.baseUrl ?? fallback?.defaultBaseURL ?? "")
            _model = State(initialValue: service.model ?? fallback?.defaultModel ?? "")
            _defaultVoice = State(initialValue: service.defaultVoice ?? "")
            _azureRegion = State(initialValue: service.options["region"]?.stringValue ?? (canonical == "azure" ? "global" : ""))
            _openAIInstructions = State(initialValue: service.options["instructions"]?.stringValue ?? "")
            _volcengineResourceID = State(initialValue: service.options["resourceId"]?.stringValue ?? "")
            _availability = State(initialValue: service.availability)
        case .editDevice(let service):
            let canonical = service.canonicalProvider
            let fallback = TTSProviderPreset.preset(for: canonical)
            _selectedProviderID = State(initialValue: canonical)
            _saveToServer = State(initialValue: false)
            _name = State(initialValue: service.name)
            _baseUrl = State(initialValue: service.baseUrl ?? fallback?.defaultBaseURL ?? "")
            _model = State(initialValue: service.model ?? fallback?.defaultModel ?? "")
            _defaultVoice = State(initialValue: service.defaultVoice ?? "")
            _azureRegion = State(initialValue: service.options["region"]?.stringValue ?? (canonical == "azure" ? "global" : ""))
            _openAIInstructions = State(initialValue: service.options["instructions"]?.stringValue ?? "")
            _volcengineResourceID = State(initialValue: service.options["resourceId"]?.stringValue ?? "")
            _availability = State(initialValue: "user")
        }
    }

    private var isCreating: Bool {
        if case .create = mode { return true }
        return false
    }

    private var hasSavedCredentials: Bool {
        switch mode {
        case .create: return false
        case .editServer(let service): return service.credentialsConfigured
        case .editDevice(let service): return DeviceTTSStore.shared.hasCredentials(for: service)
        }
    }

    private var canEditAvailability: Bool {
        if case .editServer(let service) = mode {
            return isOwner && service.mine
        }
        return false
    }

    private var selectedPreset: TTSProviderPreset {
        presets.first { $0.id == selectedProviderID }
            ?? TTSProviderPreset.preset(for: selectedProviderID)
            ?? TTSProviderPreset.catalog[0]
    }

    private var isAzure: Bool { selectedProviderID == "azure" }
    private var isAliyun: Bool { selectedProviderID == "aliyun" }
    private var needsModel: Bool { TTSProviderPreset.requiresModel(for: selectedProviderID) }

    private var canSubmit: Bool {
        guard !saving, !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return false }
        if isAzure, azureRegion.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return false }
        if needsModel, model.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return false }
        if isCreating {
            if isAliyun {
                return !aliyunAppKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                    && !aliyunAccessKeyID.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                    && !aliyunAccessKeySecret.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            }
            return !apiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }
        return true
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    HStack {
                        Text(bookDockText("服务商"))
                        Spacer()
                        Menu {
                            ForEach(presets) { preset in
                                Button {
                                    applyProviderChange(preset)
                                } label: {
                                    if preset.id == selectedProviderID {
                                        Label(preset.name, systemImage: "checkmark")
                                    } else {
                                        Text(preset.name)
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

                    if isAzure {
                        LabeledContent("Region") {
                            TextField("global", text: $azureRegion)
                                .multilineTextAlignment(.trailing)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                        }
                    } else {
                        LabeledContent(bookDockText("API 地址")) {
                            TextField(selectedPreset.defaultBaseURL ?? "https://...", text: $baseUrl)
                                .multilineTextAlignment(.trailing)
                                .keyboardType(.URL)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                        }
                    }

                    if needsModel {
                        LabeledContent(bookDockText("模型")) {
                            TextField(selectedPreset.defaultModel ?? bookDockText("必填"), text: $model)
                                .multilineTextAlignment(.trailing)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                        }
                    }
                }

                Section {
                    if isAliyun {
                        LabeledContent("App Key") {
                            SecureField(secretPlaceholder, text: $aliyunAppKey)
                                .multilineTextAlignment(.trailing)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                        }
                        LabeledContent("Access Key ID") {
                            TextField(secretPlaceholder, text: $aliyunAccessKeyID)
                                .multilineTextAlignment(.trailing)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                        }
                        LabeledContent("Access Key Secret") {
                            SecureField(secretPlaceholder, text: $aliyunAccessKeySecret)
                                .multilineTextAlignment(.trailing)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                        }
                    } else {
                        LabeledContent("API Key") {
                            SecureField(secretPlaceholder, text: $apiKey)
                                .multilineTextAlignment(.trailing)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                        }
                    }
                } header: {
                    Text(bookDockText("凭证"))
                }

                Section(bookDockText("语音参数")) {
                    LabeledContent(bookDockText("默认声音")) {
                        TextField(selectedPreset.defaultVoicePlaceholder, text: $defaultVoice)
                            .multilineTextAlignment(.trailing)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                    }

                    if selectedProviderID == "openai" {
                        VStack(alignment: .leading, spacing: 6) {
                            Text(bookDockText("朗读指令"))
                                .font(.subheadline)
                            TextField(bookDockText("可选，用于控制语气和风格"), text: $openAIInstructions, axis: .vertical)
                                .lineLimit(3...6)
                        }
                    }

                    if selectedProviderID == "volcengine" {
                        LabeledContent("Resource ID") {
                            TextField("seed-tts-2.0", text: $volcengineResourceID)
                                .multilineTextAlignment(.trailing)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                        }
                    }
                }

                if canEditAvailability {
                    ResourceSharingSection(availability: $availability)
                }

                Section {
                    Button {
                        runTest()
                    } label: {
                        HStack {
                            Label(testing ? bookDockText("正在测试…") : bookDockText("测试连接"), systemImage: "waveform")
                            Spacer()
                            if testing {
                                ProgressView()
                            } else if let testFeedback {
                                Image(systemName: testFeedback.ok ? "checkmark.circle.fill" : "xmark.circle.fill")
                                    .foregroundStyle(testFeedback.ok ? .green : .red)
                            }
                        }
                    }
                    .disabled(testing || saving)

                    if let testFeedback {
                        Text(testFeedback.message)
                            .font(.footnote)
                            .foregroundStyle(testFeedback.ok ? .green : .red)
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
            .navigationTitle(isCreating ? bookDockText("添加朗读服务") : bookDockText("编辑朗读服务"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) { onDismiss() }
                        .disabled(saving)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("保存")) { save() }
                        .disabled(!canSubmit)
                }
            }
        }
        .tint(.primary)
    }

    private var secretPlaceholder: String {
        hasSavedCredentials ? bookDockText("已配置（留空不变）") : bookDockText("必填")
    }

    private func applyProviderChange(_ preset: TTSProviderPreset) {
        let previousDefaultName = selectedPreset.name
        selectedProviderID = preset.id
        if isCreating && (name.isEmpty || name == previousDefaultName) {
            name = preset.name
        }
        baseUrl = preset.defaultBaseURL ?? ""
        model = preset.defaultModel ?? ""
        if preset.id == "azure" && azureRegion.isEmpty { azureRegion = "global" }
        if preset.id == "volcengine" && volcengineResourceID.isEmpty { volcengineResourceID = "seed-tts-2.0" }
        testFeedback = nil
    }

    private func collectedOptions() -> [String: InstanceSpeechService.Option] {
        var options: [String: InstanceSpeechService.Option] = [:]
        if isAzure {
            let trimmed = azureRegion.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty { options["region"] = .text(trimmed) }
        }
        if selectedProviderID == "openai" {
            let trimmed = openAIInstructions.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty { options["instructions"] = .text(trimmed) }
        }
        if selectedProviderID == "volcengine" {
            let trimmed = volcengineResourceID.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty { options["resourceId"] = .text(trimmed) }
        }
        return options
    }

    private func collectedSecrets() -> [String: String] {
        var secrets: [String: String] = [:]
        if isAliyun {
            let appKey = aliyunAppKey.trimmingCharacters(in: .whitespacesAndNewlines)
            let keyID = aliyunAccessKeyID.trimmingCharacters(in: .whitespacesAndNewlines)
            let keySecret = aliyunAccessKeySecret.trimmingCharacters(in: .whitespacesAndNewlines)
            if !appKey.isEmpty { secrets["appKey"] = appKey }
            if !keyID.isEmpty { secrets["accessKeyId"] = keyID }
            if !keySecret.isEmpty { secrets["accessKeySecret"] = keySecret }
        } else {
            let key = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
            if !key.isEmpty { secrets["apiKey"] = key }
        }
        return secrets
    }

    private func draftDeviceService(id: UUID = UUID(), enabled: Bool = true) -> DeviceTTSService {
        let trimmedBase = isAzure ? nil : baseUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedModel = needsModel ? model.trimmingCharacters(in: .whitespacesAndNewlines) : nil
        let trimmedVoice = defaultVoice.trimmingCharacters(in: .whitespacesAndNewlines)
        return DeviceTTSService(
            id: id,
            name: name.trimmingCharacters(in: .whitespacesAndNewlines),
            provider: selectedProviderID,
            baseUrl: (trimmedBase?.isEmpty == false) ? trimmedBase : nil,
            model: (trimmedModel?.isEmpty == false) ? trimmedModel : nil,
            defaultVoice: trimmedVoice.isEmpty ? nil : trimmedVoice,
            options: collectedOptions(),
            enabled: enabled
        )
    }

    private func runTest() {
        guard !testing else { return }
        testing = true
        testFeedback = nil
        errorMessage = nil
        Task {
            defer { testing = false }
            do {
                switch mode {
                case .editServer(let service):
                    guard let server else { throw ServerError.status(401) }
                    let enteredSecrets = collectedSecrets()
                    if !enteredSecrets.isEmpty {
                        let trimmedBase = isAzure ? "" : baseUrl.trimmingCharacters(in: .whitespacesAndNewlines)
                        let draft = InstanceSpeechServiceDraft(
                            name: name.trimmingCharacters(in: .whitespacesAndNewlines),
                            provider: selectedProviderID,
                            baseUrl: trimmedBase.isEmpty ? nil : URL(string: trimmedBase),
                            model: needsModel ? model.trimmingCharacters(in: .whitespacesAndNewlines) : nil,
                            defaultVoice: defaultVoice.trimmingCharacters(in: .whitespacesAndNewlines).nilIfEmpty,
                            options: collectedOptions(),
                            secrets: enteredSecrets
                        )
                        _ = try await server.testSpeechServiceDraft(draft)
                    } else {
                        _ = try await server.testSpeechService(service.id)
                    }
                case .create where saveToServer:
                    guard let server else { throw ServerError.status(401) }
                    let trimmedBase = isAzure ? "" : baseUrl.trimmingCharacters(in: .whitespacesAndNewlines)
                    let draft = InstanceSpeechServiceDraft(
                        name: name.trimmingCharacters(in: .whitespacesAndNewlines),
                        provider: selectedProviderID,
                        baseUrl: trimmedBase.isEmpty ? nil : URL(string: trimmedBase),
                        model: needsModel ? model.trimmingCharacters(in: .whitespacesAndNewlines) : nil,
                        defaultVoice: defaultVoice.trimmingCharacters(in: .whitespacesAndNewlines).nilIfEmpty,
                        options: collectedOptions(),
                        secrets: collectedSecrets()
                    )
                    _ = try await server.testSpeechServiceDraft(draft)
                case .create:
                    try await DeviceTTSStore.shared.testDraft(service: draftDeviceService(), secrets: collectedSecrets())
                case .editDevice(let service):
                    try await DeviceTTSStore.shared.testDraft(
                        service: draftDeviceService(id: service.id, enabled: service.enabled),
                        secrets: collectedSecrets()
                    )
                }
                testFeedback = (true, bookDockText("连接测试成功。"))
            } catch {
                testFeedback = (false, BookDockServer.userFacingMessage(for: error))
            }
        }
    }

    private func save() {
        guard !saving else { return }
        saving = true
        errorMessage = nil
        Task {
            defer { saving = false }
            do {
                let options = collectedOptions()
                let secrets = collectedSecrets()
                let trimmedName = name.trimmingCharacters(in: .whitespacesAndNewlines)
                let trimmedBase = isAzure ? nil : baseUrl.trimmingCharacters(in: .whitespacesAndNewlines).nilIfEmpty
                let trimmedModel = needsModel ? model.trimmingCharacters(in: .whitespacesAndNewlines).nilIfEmpty : nil
                let trimmedVoice = defaultVoice.trimmingCharacters(in: .whitespacesAndNewlines).nilIfEmpty

                switch mode {
                case .create where saveToServer:
                    guard let server else { throw ServerError.status(401) }
                    var body: [String: Any] = [
                        "name": trimmedName,
                        "provider": selectedProviderID,
                        "options": options.mapValues(\.jsonValue),
                        "secrets": secrets,
                    ]
                    body["baseUrl"] = trimmedBase ?? NSNull()
                    body["model"] = trimmedModel ?? NSNull()
                    body["defaultVoice"] = trimmedVoice ?? NSNull()
                    let _: InstanceSpeechService = try await server.manageReaderService(
                        .speechServices,
                        method: "POST",
                        body: body
                    )
                case .editServer(let service):
                    guard let server else { throw ServerError.status(401) }
                    var body: [String: Any] = [
                        "name": trimmedName,
                        "provider": selectedProviderID,
                        "options": options.mapValues(\.jsonValue),
                    ]
                    body["baseUrl"] = trimmedBase ?? NSNull()
                    body["model"] = trimmedModel ?? NSNull()
                    body["defaultVoice"] = trimmedVoice ?? NSNull()
                    if !secrets.isEmpty { body["secrets"] = secrets }
                    if canEditAvailability { body["availability"] = availability }
                    let _: InstanceSpeechService = try await server.manageReaderService(
                        .speechServices,
                        method: "PUT",
                        path: [service.id],
                        body: body
                    )
                case .create:
                    let deviceService = draftDeviceService()
                    try DeviceTTSStore.shared.saveStandaloneService(deviceService, secrets: secrets)
                case .editDevice(let service):
                    let updated = draftDeviceService(id: service.id, enabled: service.enabled)
                    try DeviceTTSStore.shared.saveStandaloneService(updated, secrets: secrets)
                }
                await onSaved()
                onDismiss()
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }
}

private struct TTSServiceReadOnlySheet: View {
    let service: InstanceSpeechService
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    LabeledContent(bookDockText("服务商")) {
                        HStack(spacing: 6) {
                            AIBrandIcon(name: service.name, provider: service.provider, size: 20)
                            Text(TTSProviderPreset.displayName(for: service.provider))
                        }
                    }
                    LabeledContent(bookDockText("名称"), value: service.name)
                    if let model = service.model, !model.isEmpty {
                        LabeledContent(bookDockText("模型"), value: model)
                    }
                    if let voice = service.defaultVoice, !voice.isEmpty {
                        LabeledContent(bookDockText("默认声音"), value: voice)
                    }
                } footer: {
                    Text(bookDockText("仅发布者可编辑此朗读服务。"))
                }
            }
            .navigationTitle(service.name)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("完成")) { dismiss() }
                }
            }
        }
        .presentationDetents([.medium])
        .tint(.primary)
    }
}

private extension String {
    var nilIfEmpty: String? {
        isEmpty ? nil : self
    }
}

// MARK: - Previews

#Preview("朗读服务 · 混合已登录") {
    NavigationStack {
        TTSSettingsView(
            server: nil,
            previewState: TTSSettingsPreviewState(
                isSignedIn: true,
                isOwner: true,
                serverServices: [
                    InstanceSpeechService(
                        id: "tts-1",
                        name: "通义千问朗读",
                        provider: "dashscope",
                        baseUrl: "https://dashscope.aliyuncs.com",
                        model: "qwen3-tts-instruct-flash",
                        defaultVoice: "Cherry",
                        options: [:],
                        credentialsConfigured: true,
                        enabled: true,
                        order: 10,
                        availability: "user",
                        mine: true
                    ),
                    InstanceSpeechService(
                        id: "tts-2",
                        name: "共享 Azure 语音",
                        provider: "azure",
                        baseUrl: nil,
                        model: nil,
                        defaultVoice: "zh-CN-XiaoxiaoNeural",
                        options: ["region": .text("eastasia")],
                        credentialsConfigured: true,
                        enabled: true,
                        order: 20,
                        availability: "instance",
                        mine: false
                    ),
                ],
                deviceServices: [
                    DeviceTTSService(
                        name: "本机 MiniMax",
                        provider: "minimax",
                        baseUrl: "https://api.minimaxi.com",
                        model: "speech-2.8-turbo",
                        defaultVoice: "Chinese (Mandarin)_Male_Announcer",
                        enabled: true
                    )
                ]
            )
        )
    }
}

#Preview("朗读服务 · 仅本机") {
    NavigationStack {
        TTSSettingsView(
            server: nil,
            previewState: TTSSettingsPreviewState(
                isSignedIn: false,
                deviceServices: [
                    DeviceTTSService(
                        name: "OpenAI TTS",
                        provider: "openai",
                        baseUrl: "https://api.openai.com/v1",
                        model: "gpt-4o-mini-tts",
                        defaultVoice: "alloy",
                        enabled: true
                    ),
                    DeviceTTSService(
                        name: "火山引擎",
                        provider: "volcengine",
                        baseUrl: "https://openspeech.bytedance.com/api/v3/tts/unidirectional",
                        model: "seed-tts-2.0",
                        defaultVoice: "zh_male_ruyaqingnian_uranus_bigtts",
                        enabled: false
                    ),
                ]
            )
        )
    }
}

#Preview("朗读服务 · 空状态") {
    NavigationStack {
        TTSSettingsView(
            server: nil,
            previewState: TTSSettingsPreviewState(isSignedIn: false)
        )
    }
}

#Preview("朗读服务 · 加载失败") {
    NavigationStack {
        TTSSettingsView(
            server: nil,
            previewState: TTSSettingsPreviewState(
                isSignedIn: true,
                loadError: "无法连接到服务器，请检查网络后重试。"
            )
        )
    }
}
