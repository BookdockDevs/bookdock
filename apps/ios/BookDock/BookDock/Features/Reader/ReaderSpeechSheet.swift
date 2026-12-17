import AVFoundation
import SwiftUI

struct ReaderSpeechPill: View {
    let state: ReaderSpeech.State
    let onTogglePause: () -> Void
    let onOpenSettings: () -> Void
    let onStop: () -> Void

    private var isPlaying: Bool {
        state == .playing
    }

    private var isPreparing: Bool {
        state == .preparing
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
                    if state == .failed {
                        Text(bookDockText("朗读失败"))
                            .font(.caption.weight(.medium))
                            .lineLimit(1)
                    } else {
                        Text(isPreparing ? bookDockText("准备中…") : (isPlaying ? bookDockText("朗读中") : bookDockText("已暂停")))
                            .font(.caption.weight(.medium))
                            .lineLimit(1)
                    }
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
        ("zh-CN-XiaoxiaoNeural", "晓晓 (zh-CN)"),
        ("zh-CN-YunxiNeural", "云希 (zh-CN)"),
        ("zh-CN-YunjianNeural", "云健 (zh-CN)"),
        ("en-US-JennyNeural", "Jenny (en-US)"),
        ("en-US-GuyNeural", "Guy (en-US)"),
    ]

    let state: ReaderSpeech.State
    let errorMessage: String?
    let server: BookDockServer?
    @Binding var preferences: ReaderSpeechPreferences
    let onStart: () -> Void
    let onPause: () -> Void
    let onResume: () -> Void
    let onStop: () -> Void
    var onConfigure: () -> Void = {}

    @Environment(\.dismiss) private var dismiss
    @State private var services: [InstanceSpeechService]? = nil
    @State private var serviceVoices: [InstanceSpeechVoice]? = nil
    @State private var loadingServices = false
    @State private var loadingVoices = false
    @State private var loadedServices = false
    @State private var serviceListFailed = false
    @State private var voiceListFailed = false
    @State private var voiceReload = 0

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

    private var hasKnownServices: Bool {
        loadedServices || server?.cachedSpeechServices != nil
    }

    private var sourceUnavailable: Bool {
        guard preferences.engine != .system else { return false }
        guard server?.account != nil else { return true }
        guard preferences.engine == .service else { return false }
        guard let id = preferences.serviceID, !id.isEmpty else { return true }
        return hasKnownServices && !serviceOptions.contains { $0.id == id }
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

    private var engineSelectionKey: String {
        switch preferences.engine {
        case .system: return "system"
        case .edge: return "edge"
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

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Picker(bookDockText("朗读引擎"), selection: Binding(
                        get: { engineSelectionKey },
                        set: { key in updateEngine(from: key) }
                    )) {
                        Text(bookDockText("系统语音")).tag("system")
                        if server?.account != nil {
                            Text("Edge TTS").tag("edge")
                            ForEach(serviceOptions) { service in
                                Text(service.name).tag("service:\(service.id)")
                            }
                        }
                        if sourceUnavailable || (preferences.engine == .service
                            && !serviceOptions.contains { $0.id == preferences.serviceID }) {
                            Text(bookDockText("已选朗读来源")).tag(engineSelectionKey)
                        }
                    }

                    voicePickerRow

                    VStack(alignment: .leading, spacing: 8) {
                        HStack {
                            Text(bookDockText("语速"))
                            Spacer()
                            Text(String(format: "%.1f×", preferences.rate))
                                .font(.subheadline.monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                        HStack(spacing: 10) {
                            Button {
                                adjustRate(by: -0.1)
                            } label: {
                                Image(systemName: "minus.circle")
                                    .font(.title3)
                            }
                            .buttonStyle(.borderless)
                            .disabled(preferences.rate <= 0.5)
                            .accessibilityLabel(bookDockText("减慢语速"))

                            Slider(
                                value: Binding(
                                    get: { preferences.rate },
                                    set: { next in setRate(next) }
                                ),
                                in: 0.5...2.0,
                                step: 0.1
                            )

                            Button {
                                adjustRate(by: 0.1)
                            } label: {
                                Image(systemName: "plus.circle")
                                    .font(.title3)
                            }
                            .buttonStyle(.borderless)
                            .disabled(preferences.rate >= 2.0)
                            .accessibilityLabel(bookDockText("加快语速"))
                        }
                    }
                    .padding(.vertical, 2)
                } footer: {
                    if let statusFooterText {
                        Text(statusFooterText)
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
            .scrollBounceBehavior(.basedOnSize)
            .safeAreaInset(edge: .bottom, spacing: 0) {
                transportBar
            }
            .navigationTitle(bookDockText("朗读"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("完成")) {
                        dismiss()
                    }
                }
            }
        }
        .presentationDetents([.height(fittedDetentHeight), .large])
        .presentationDragIndicator(.visible)
        .presentationBackgroundInteraction(.enabled(upThrough: .height(fittedDetentHeight)))
        .task { await loadServerServices() }
        .task(id: "\(engineSelectionKey):\(voiceReload)") { await loadVoicesIfNeeded() }
    }

    private var transportBar: some View {
        HStack(spacing: 10) {
            Button {
                handlePrimaryAction()
            } label: {
                HStack(spacing: 8) {
                    if state == .preparing {
                        ProgressView()
                            .controlSize(.small)
                    } else {
                        Image(systemName: primaryIcon)
                    }
                    Text(primaryTitle)
                }
                .font(.subheadline.weight(.semibold))
                .frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent)
            .controlSize(.large)
            .disabled(state == .preparing || (sourceUnavailable && !isActive))

            if isActive {
                Button {
                    onStop()
                } label: {
                    Image(systemName: "stop.fill")
                        .font(.subheadline.weight(.semibold))
                        .frame(minWidth: 24)
                }
                .buttonStyle(.bordered)
                .controlSize(.large)
                .accessibilityLabel(bookDockText("停止"))
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 10)
        .padding(.bottom, 12)
        .background(Color(.systemGroupedBackground))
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
        case .service:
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
                        Text("\(voice.name) (\(voice.lang))").tag(voice.id)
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

    private func adjustRate(by delta: Double) {
        setRate(preferences.rate + delta)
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
        } else if key.hasPrefix("service:") {
            preferences.engine = .service
            preferences.serviceID = String(key.dropFirst(8))
            preferences.voiceID = nil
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
            if effectiveServiceVoices.isEmpty { voiceListFailed = true }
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
