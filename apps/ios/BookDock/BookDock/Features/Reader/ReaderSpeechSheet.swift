import AVFoundation
import SwiftUI

struct ReaderSpeechPill: View {
    let state: ReaderSpeech.State
    @ObservedObject var sleepTimer: ReaderSleepTimer
    let onTogglePause: () -> Void
    let onOpenSettings: () -> Void
    let onStop: () -> Void

    private var isPlaying: Bool {
        state == .playing
    }

    private var isPreparing: Bool {
        state == .preparing
    }

    private var pillLabel: String {
        if state == .failed { return bookDockText("朗读失败") }
        if isPreparing { return bookDockText("准备中…") }
        if sleepTimer.mode == .minutes && sleepTimer.remainingSeconds > 0 {
            return sleepTimer.formattedCountdown
        }
        return isPlaying ? bookDockText("朗读中") : bookDockText("已暂停")
    }

    var body: some View {
        HStack(spacing: 4) {
            Button(action: onTogglePause) {
                HStack(spacing: 6) {
                    if isPreparing {
                        ProgressView()
                            .controlSize(.mini)
                    } else {
                        Image(systemName: state == .failed ? "exclamationmark.circle" : (isPlaying ? "pause.fill" : "play.fill"))
                            .font(.caption.weight(.semibold))
                    }
                    Text(pillLabel)
                        .font(.caption.weight(.medium).monospacedDigit())
                        .lineLimit(1)
                }
                .padding(.leading, 12)
                .padding(.trailing, 8)
                .frame(height: 36)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(isPreparing)

            Divider()
                .frame(height: 16)
                .opacity(0.3)

            Button(action: onOpenSettings) {
                Image(systemName: "slider.horizontal.3")
                    .font(.caption.weight(.semibold))
                    .frame(width: 32, height: 36)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(bookDockText("朗读设置"))

            Button(action: onStop) {
                Image(systemName: "stop.fill")
                    .font(.caption.weight(.semibold))
                    .frame(width: 32, height: 36)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .padding(.trailing, 4)
            .accessibilityLabel(bookDockText("停止"))
        }
        .foregroundStyle(.primary)
        .readerGlass(in: Capsule())
    }
}

struct ReaderSpeechSheet: View {
    private static let edgeVoices: [(id: String, name: String)] = [
        ("zh-CN-XiaoxiaoNeural", "Xiaoxiao (zh-CN)"),
        ("zh-CN-YunxiNeural", "Yunxi (zh-CN)"),
        ("zh-CN-YunjianNeural", "Yunjian (zh-CN)"),
        ("zh-CN-XiaoyiNeural", "Xiaoyi (zh-CN)"),
        ("zh-CN-liaoning-XiaobeiNeural", "Xiaobei (zh-CN)"),
        ("zh-TW-HsiaoChenNeural", "HsiaoChen (zh-TW)"),
        ("en-US-AriaNeural", "Aria (en-US)"),
        ("en-US-GuyNeural", "Guy (en-US)"),
        ("en-US-JennyNeural", "Jenny (en-US)"),
        ("en-GB-SoniaNeural", "Sonia (en-GB)"),
        ("ja-JP-NanamiNeural", "Nanami (ja-JP)"),
        ("ko-KR-SunHiNeural", "SunHi (ko-KR)"),
    ]

    let state: ReaderSpeech.State
    let errorMessage: String?
    let server: BookDockServer?
    @Binding var preferences: ReaderSpeechPreferences
    var sleepTimer: ReaderSleepTimer? = nil
    let onStart: () -> Void
    let onPause: () -> Void
    let onResume: () -> Void
    let onStop: () -> Void
    var onPrevChapter: () -> Void = {}
    var onNextChapter: () -> Void = {}
    var onRecenter: () -> Void = {}
    var onReadFromHere: () -> Void = {}
    var onConfigure: () -> Void = {}

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dismiss) private var dismiss
    @State private var services: [InstanceSpeechService]? = nil
    @State private var deviceServices: [DeviceTTSService] = DeviceTTSStore.shared.standaloneServices()
    @State private var serviceVoices: [InstanceSpeechVoice]? = nil
    @State private var loadingServices = false
    @State private var loadingVoices = false
    @State private var loadedServices = false
    @State private var serviceListFailed = false
    @State private var voiceListFailed = false
    @State private var voiceReload = 0
    @State private var showingServiceManager = false

    private var isActive: Bool {
        state == .preparing || state == .playing || state == .paused
    }

    private var effectiveServices: [InstanceSpeechService] {
        services ?? server?.cachedSpeechServices ?? []
    }

    private var effectiveServiceVoices: [InstanceSpeechVoice] {
        if let serviceVoices { return serviceVoices }
        guard preferences.engine == .service, let serviceID = preferences.serviceID else { return [] }
        return server?.cachedSpeechVoices(serviceID: serviceID) ?? []
    }

    private var serviceOptions: [InstanceSpeechService] {
        effectiveServices.filter { $0.enabled && $0.credentialsConfigured }
    }

    private var deviceServiceOptions: [DeviceTTSService] {
        deviceServices.filter { $0.enabled && DeviceTTSStore.shared.hasCredentials(for: $0) }
    }

    private var hasKnownServices: Bool {
        loadedServices || server?.cachedSpeechServices != nil
    }

    private var sourceUnavailable: Bool {
        switch preferences.engine {
        case .system, .edge:
            return false
        case .deviceService:
            guard let id = preferences.serviceID, let uuid = UUID(uuidString: id) else { return true }
            return !deviceServiceOptions.contains { $0.id == uuid }
        case .service:
            guard server?.account != nil else { return true }
            guard let id = preferences.serviceID, !id.isEmpty else { return true }
            return hasKnownServices && !serviceOptions.contains { $0.id == id }
        }
    }

    private var primaryTitle: String {
        switch state {
        case .preparing: return bookDockText("准备中…")
        case .playing: return bookDockText("暂停")
        case .paused: return bookDockText("继续")
        case .idle: return bookDockText("开始朗读")
        case .failed: return bookDockText("重试")
        }
    }

    private var primaryIcon: String {
        state == .playing ? "pause.fill" : "play.fill"
    }

    private var sortedSystemVoices: [AVSpeechSynthesisVoice] {
        ReaderSpeech.systemVoices().sorted { lhs, rhs in
            let lZh = lhs.language.hasPrefix("zh")
            let rZh = rhs.language.hasPrefix("zh")
            if lZh != rZh { return lZh }
            return lhs.name.localizedCaseInsensitiveCompare(rhs.name) == .orderedAscending
        }
    }

    private var selectedEngineTitle: String {
        switch preferences.engine {
        case .system:
            return bookDockText("系统语音")
        case .edge:
            return "Edge TTS"
        case .service:
            if let match = serviceOptions.first(where: { $0.id == preferences.serviceID }) {
                return match.name
            }
            return bookDockText("已选朗读来源")
        case .deviceService:
            if let match = deviceServiceOptions.first(where: { $0.id.uuidString == preferences.serviceID }) {
                return match.name
            }
            return bookDockText("已选朗读来源")
        }
    }

    private var selectedEngineProvider: String? {
        switch preferences.engine {
        case .system, .edge:
            return nil
        case .service:
            return serviceOptions.first(where: { $0.id == preferences.serviceID })?.provider
        case .deviceService:
            return deviceServiceOptions.first(where: { $0.id.uuidString == preferences.serviceID })?.canonicalProvider
        }
    }

    private var engineSelectionKey: String {
        switch preferences.engine {
        case .system: return "system"
        case .edge: return "edge"
        case .deviceService: return "device:\(preferences.serviceID ?? "")"
        case .service: return "service:\(preferences.serviceID ?? "")"
        }
    }

    private var statusFooterText: String? {
        var messages: [String] = []
        if let errorMessage, state == .failed, !errorMessage.isEmpty {
            messages.append(errorMessage)
        }
        if sourceUnavailable {
            let unavailable = bookDockText("所选朗读来源暂不可用。")
            if !messages.contains(unavailable) { messages.append(unavailable) }
        } else if serviceListFailed {
            messages.append(bookDockText("无法读取实例朗读服务。"))
        }
        return messages.isEmpty ? nil : messages.joined(separator: "\n")
    }

    private var hasRecoveryActions: Bool {
        serviceListFailed || (!isActive && preferences.engine != .system && (state == .failed || sourceUnavailable))
    }

    private var fittedDetentHeight: CGFloat {
        var height: CGFloat = 344
        if statusFooterText != nil { height += 36 }
        if hasRecoveryActions { height += 64 }
        return height
    }

    private var panelBackground: Color { readerPanelBackground(for: colorScheme) }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    HStack {
                        Text(bookDockText("朗读引擎"))
                        Spacer()
                        Menu {
                            Button {
                                updateEngine(from: "system")
                            } label: {
                                if engineSelectionKey == "system" {
                                    Label(bookDockText("系统语音"), systemImage: "checkmark")
                                } else {
                                    Text(bookDockText("系统语音"))
                                }
                            }
                            Button {
                                updateEngine(from: "edge")
                            } label: {
                                if engineSelectionKey == "edge" {
                                    Label("Edge TTS", systemImage: "checkmark")
                                } else {
                                    Text("Edge TTS")
                                }
                            }
                            if server?.account != nil, !serviceOptions.isEmpty {
                                Section {
                                    ForEach(serviceOptions) { service in
                                        let key = "service:\(service.id)"
                                        Button {
                                            updateEngine(from: key)
                                        } label: {
                                            if engineSelectionKey == key {
                                                Label(service.name, systemImage: "checkmark")
                                            } else {
                                                Text(service.name)
                                            }
                                        }
                                    }
                                }
                            }
                            if !deviceServiceOptions.isEmpty {
                                Section {
                                    ForEach(deviceServiceOptions) { service in
                                        let key = "device:\(service.id.uuidString)"
                                        Button {
                                            updateEngine(from: key)
                                        } label: {
                                            if engineSelectionKey == key {
                                                Label(service.name, systemImage: "checkmark")
                                            } else {
                                                Text(service.name)
                                            }
                                        }
                                    }
                                }
                            }
                        } label: {
                            HStack(spacing: 6) {
                                if let provider = selectedEngineProvider {
                                    AIBrandIcon(name: selectedEngineTitle, provider: provider, size: 20)
                                } else {
                                    Image(systemName: preferences.engine == .edge ? "globe" : "waveform")
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(.secondary)
                                }
                                Text(selectedEngineTitle)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                                Image(systemName: "chevron.up.chevron.down")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(.secondary)
                            }
                        }
                        .tint(.primary)
                    }

                    voicePickerRow

                    ReaderStepperSliderRow(
                        title: bookDockText("语速"),
                        valueLabel: String(format: "%.1f×", preferences.rate),
                        value: Binding(get: { preferences.rate }, set: { setRate($0) }),
                        range: 0.5...2.0,
                        step: 0.1,
                        increment: 0.1,
                        decreaseLabel: bookDockText("减慢语速"),
                        increaseLabel: bookDockText("加快语速")
                    )

                    if let sleepTimer {
                        ReaderSleepTimerRow(sleepTimer: sleepTimer)
                    }
                } footer: {
                    if let statusFooterText {
                        Text(statusFooterText)
                    }
                }

                if isActive {
                    Section {
                        HStack(spacing: 8) {
                            Button {
                                onPrevChapter()
                            } label: {
                                Label(bookDockText("上一章"), systemImage: "backward.end.fill")
                                    .font(.footnote.weight(.medium))
                                    .frame(maxWidth: .infinity, minHeight: 36)
                                    .background(.quaternary, in: RoundedRectangle(cornerRadius: 10))
                            }
                            .buttonStyle(.plain)

                            Button {
                                onNextChapter()
                            } label: {
                                Label(bookDockText("下一章"), systemImage: "forward.end.fill")
                                    .font(.footnote.weight(.medium))
                                    .frame(maxWidth: .infinity, minHeight: 36)
                                    .background(.quaternary, in: RoundedRectangle(cornerRadius: 10))
                            }
                            .buttonStyle(.plain)
                        }
                        HStack(spacing: 8) {
                            Button {
                                onRecenter()
                            } label: {
                                Label(bookDockText("回到朗读位置"), systemImage: "scope")
                                    .font(.footnote.weight(.medium))
                                    .frame(maxWidth: .infinity, minHeight: 36)
                                    .background(.quaternary, in: RoundedRectangle(cornerRadius: 10))
                            }
                            .buttonStyle(.plain)

                            Button {
                                onReadFromHere()
                            } label: {
                                Label(bookDockText("从当前页朗读"), systemImage: "play.fill")
                                    .font(.footnote.weight(.medium))
                                    .frame(maxWidth: .infinity, minHeight: 36)
                                    .background(.quaternary, in: RoundedRectangle(cornerRadius: 10))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }

                if hasRecoveryActions {
                    Section {
                        if serviceListFailed {
                            Button(bookDockText("重新加载朗读服务")) { Task { await loadServerServices(force: true) } }
                        }
                        if !isActive && preferences.engine != .system && (state == .failed || sourceUnavailable) {
                            Button(bookDockText("用系统语音继续")) {
                                updateEngine(from: "system")
                                onStart()
                            }
                        }
                    }
                }
            }
            .scrollContentBackground(.hidden)
            .background(panelBackground)
            .scrollBounceBehavior(.basedOnSize)
            .safeAreaInset(edge: .bottom, spacing: 0) {
                transportBar
            }
            .navigationTitle(bookDockText("朗读"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(bookDockText("管理服务")) {
                        showingServiceManager = true
                    }
                    .foregroundStyle(.primary)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("完成")) {
                        dismiss()
                    }
                    .foregroundStyle(.primary)
                }
            }
            .sheet(isPresented: $showingServiceManager) {
                NavigationStack {
                    TTSSettingsView(server: server) {
                        deviceServices = DeviceTTSStore.shared.standaloneServices()
                        Task { await loadServerServices(force: true) }
                        voiceReload += 1
                    }
                    .toolbar {
                        ToolbarItem(placement: .topBarLeading) {
                            Button(bookDockText("完成")) {
                                showingServiceManager = false
                            }
                        }
                    }
                }
                .tint(.primary)
            }
        }
        .presentationBackground(panelBackground)
        .presentationDetents([.height(fittedDetentHeight), .large])
        .presentationDragIndicator(.visible)
        .presentationBackgroundInteraction(.enabled(upThrough: .height(fittedDetentHeight)))
        .task {
            deviceServices = DeviceTTSStore.shared.standaloneServices()
            await loadServerServices()
        }
        .task(id: "\(engineSelectionKey):\(voiceReload)") { await loadVoicesIfNeeded() }
    }

    private var transportBar: some View {
        ReaderTransportBar(
            title: primaryTitle,
            icon: primaryIcon,
            loading: state == .preparing,
            disabled: state == .preparing || (sourceUnavailable && !isActive),
            background: panelBackground,
            onPrimary: handlePrimaryAction,
            onStop: isActive ? onStop : nil
        )
    }

    @ViewBuilder
    private var voicePickerRow: some View {
        switch preferences.engine {
        case .system:
            Picker(bookDockText("声音"), selection: Binding(
                get: { preferences.voiceID ?? "" },
                set: { next in updateVoice(next) }
            )) {
                Text(bookDockText("系统默认")).tag("")
                ForEach(sortedSystemVoices, id: \.identifier) { voice in
                    Text("\(voice.name) (\(voice.language))").tag(voice.identifier)
                }
                if let id = preferences.voiceID, !sortedSystemVoices.contains(where: { $0.identifier == id }) {
                    Text(bookDockText("已选声音不可用")).tag(id)
                }
            }
        case .edge:
            Picker(bookDockText("声音"), selection: Binding(
                get: { preferences.voiceID ?? "" },
                set: { next in updateVoice(next) }
            )) {
                Text(bookDockText("默认语音")).tag("")
                ForEach(Self.edgeVoices, id: \.id) { voice in
                    Text(voice.name).tag(voice.id)
                }
            }
        case .service, .deviceService:
            if sourceUnavailable {
                EmptyView()
            } else if loadingVoices && effectiveServiceVoices.isEmpty {
                HStack {
                    Text(bookDockText("声音"))
                    Spacer()
                    ProgressView()
                }
            } else {
                Picker(bookDockText("声音"), selection: Binding(
                    get: { preferences.voiceID ?? "" },
                    set: { next in updateVoice(next) }
                )) {
                    Text(bookDockText("服务默认")).tag("")
                    ForEach(effectiveServiceVoices) { voice in
                        Text(voice.lang.isEmpty ? voice.name : "\(voice.name) (\(voice.lang))").tag(voice.id)
                    }
                    if let id = preferences.voiceID, !effectiveServiceVoices.contains(where: { $0.id == id }) {
                        Text(id).tag(id)
                    }
                }
                if voiceListFailed {
                    Button(bookDockText("重新加载声音")) { voiceReload += 1 }
                }
            }
        }
    }

    private func handlePrimaryAction() {
        switch state {
        case .playing:
            onPause()
        case .paused:
            onResume()
            dismiss()
        case .idle, .failed:
            onStart()
        case .preparing:
            break
        }
    }

    private func setRate(_ next: Double) {
        let rounded = (min(2.0, max(0.5, next)) * 10).rounded() / 10
        guard rounded != preferences.rate else { return }
        preferences.rate = rounded
        onConfigure()
    }

    private func updateVoice(_ next: String) {
        let normalized = next.isEmpty ? nil : next
        guard normalized != preferences.voiceID else { return }
        preferences.voiceID = normalized
        onConfigure()
    }

    private func updateEngine(from key: String) {
        guard key != engineSelectionKey else { return }
        if key == "system" {
            preferences.engine = .system
            preferences.serviceID = nil
            preferences.voiceID = nil
        } else if key == "edge" {
            preferences.engine = .edge
            preferences.serviceID = nil
            preferences.voiceID = nil
        } else if key.hasPrefix("device:") {
            let id = String(key.dropFirst(7))
            let service = deviceServiceOptions.first { $0.id.uuidString == id }
            preferences.engine = .deviceService
            preferences.serviceID = id
            preferences.voiceID = service?.defaultVoice
        } else if key.hasPrefix("service:") {
            let id = String(key.dropFirst(8))
            let service = serviceOptions.first { $0.id == id }
            preferences.engine = .service
            preferences.serviceID = id
            preferences.voiceID = service?.defaultVoice
        }
        onConfigure()
    }

    private func loadServerServices(force: Bool = false) async {
        guard let server, let account = server.account, !loadingServices else { return }
        if services == nil, let cached = server.cachedSpeechServices {
            services = cached
            loadedServices = true
        }
        loadingServices = true
        defer { loadingServices = false }
        do {
            let fetched = try await server.speechServices(force: force)
            guard !Task.isCancelled, server.account == account else { return }
            services = fetched
            loadedServices = true
            serviceListFailed = false
            await DeviceTTSStore.shared.syncPersonalServices(services: fetched, account: account, server: server)
        } catch is CancellationError {
            return
        } catch {
            guard !Task.isCancelled, server.account == account else { return }
            if effectiveServices.isEmpty { serviceListFailed = true }
        }
    }

    private func loadVoicesIfNeeded() async {
        let engineKey = engineSelectionKey
        voiceListFailed = false
        if preferences.engine == .deviceService {
            guard let id = preferences.serviceID,
                  let uuid = UUID(uuidString: id),
                  let deviceService = deviceServiceOptions.first(where: { $0.id == uuid }) else {
                serviceVoices = nil
                loadingVoices = false
                return
            }
            serviceVoices = nil
            loadingVoices = true
            defer {
                if !Task.isCancelled && engineSelectionKey == engineKey {
                    loadingVoices = false
                }
            }
            do {
                let fetched = try await DeviceTTSStore.shared.listVoices(for: deviceService)
                guard !Task.isCancelled, engineSelectionKey == engineKey else { return }
                serviceVoices = fetched
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled, engineSelectionKey == engineKey else { return }
                voiceListFailed = true
            }
            return
        }
        guard preferences.engine == .service,
              let serviceID = preferences.serviceID,
              let server, let account = server.account else {
            serviceVoices = nil
            loadingVoices = false
            return
        }
        serviceVoices = server.cachedSpeechVoices(serviceID: serviceID)
        loadingVoices = serviceVoices == nil
        defer {
            if !Task.isCancelled && engineSelectionKey == engineKey && server.account == account {
                loadingVoices = false
            }
        }
        do {
            let fetched = try await server.speechVoices(serviceID: serviceID, force: voiceReload > 0)
            guard !Task.isCancelled, engineSelectionKey == engineKey, server.account == account else { return }
            serviceVoices = fetched
        } catch is CancellationError {
            return
        } catch {
            guard !Task.isCancelled, engineSelectionKey == engineKey, server.account == account else { return }
            if let synced = DeviceTTSStore.shared.syncedService(forRemoteID: serviceID, account: account),
               let fallbackVoices = try? await DeviceTTSStore.shared.listVoices(for: synced),
               !fallbackVoices.isEmpty {
                serviceVoices = fallbackVoices
            } else if effectiveServiceVoices.isEmpty {
                voiceListFailed = true
            }
        }
    }
}

#Preview("Speech Sheet - Idle") {
    @Previewable @State var prefs = ReaderSpeechPreferences()
    ZStack {
        ReaderAppearance.Palette.paper.swatchColor.ignoresSafeArea()
    }
    .sheet(isPresented: .constant(true)) {
        ReaderSpeechSheet(
            state: .idle,
            errorMessage: nil,
            server: nil,
            preferences: $prefs,
            onStart: {},
            onPause: {},
            onResume: {},
            onStop: {}
        )
    }
}

#Preview("Speech Sheet - Playing") {
    @Previewable @State var prefs = ReaderSpeechPreferences(rate: 1.2)
    ZStack {
        ReaderAppearance.Palette.paper.swatchColor.ignoresSafeArea()
    }
    .sheet(isPresented: .constant(true)) {
        ReaderSpeechSheet(
            state: .playing,
            errorMessage: nil,
            server: nil,
            preferences: $prefs,
            onStart: {},
            onPause: {},
            onResume: {},
            onStop: {}
        )
    }
}

#Preview("Speech Sheet - Instance Unavailable") {
    @Previewable @State var prefs = ReaderSpeechPreferences(engine: .service, serviceID: "preview", rate: 1.4)
    ZStack {
        ReaderAppearance.Palette.paper.swatchColor.ignoresSafeArea()
    }
    .sheet(isPresented: .constant(true)) {
        ReaderSpeechSheet(
            state: .idle,
            errorMessage: nil,
            server: nil,
            preferences: $prefs,
            onStart: {},
            onPause: {},
            onResume: {},
            onStop: {}
        )
    }
}

#Preview("Speech - Reader Controls") {
    @Previewable @State var state: ReaderSpeech.State = .idle
    @Previewable @State var showingSettings = false
    @Previewable @State var preferences = ReaderSpeechPreferences()

    ZStack {
        ReaderAppearance.Palette.paper.swatchColor.ignoresSafeArea()
        VStack {
            ReaderTopBar(
                busy: false,
                timerRunning: false,
                timerLocked: false,
                canBookmark: true,
                speechState: state,
                onClose: {},
                onBookmark: {},
                onToggleTimer: {},
                onAutoReading: {},
                onSpeech: { state = state == .idle ? .playing : .idle }
            )
            Spacer()
            if state != .idle {
                HStack {
                    Spacer()
                    ReaderSpeechPill(
                        state: state,
                        onTogglePause: { state = state == .playing ? .paused : .playing },
                        onOpenSettings: { showingSettings = true },
                        onStop: { state = .idle }
                    )
                }
                .padding(.trailing, 16)
                .padding(.bottom, 24)
            }
        }
    }
    .sheet(isPresented: $showingSettings) {
        ReaderSpeechSheet(
            state: state,
            errorMessage: nil,
            server: nil,
            preferences: $preferences,
            onStart: {
                state = .playing
                showingSettings = false
            },
            onPause: { state = .paused },
            onResume: { state = .playing },
            onStop: { state = .idle }
        )
    }
}
