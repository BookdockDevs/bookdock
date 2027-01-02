import SwiftUI

struct ReaderAutoReadingProgressBar: View {
    let state: ReaderControls.AutoReadingState?
    let isScrolling: Bool
    let enabled: Bool

    private var isVisible: Bool {
        guard enabled, let state else { return false }
        let isSmoothScroll = isScrolling && state.mode == .smooth
        return !isSmoothScroll && (state.status == .running || state.status == .paused)
    }

    var body: some View {
        if isVisible, let state {
            TimelineView(.animation(paused: state.status != .running)) { context in
                let fraction = progressFraction(for: state, at: context.date)
                GeometryReader { proxy in
                    ZStack(alignment: .leading) {
                        Rectangle()
                            .fill(Color.primary.opacity(0.12))
                        Rectangle()
                            .fill(Color.primary.opacity(0.45))
                            .frame(width: max(0, proxy.size.width * fraction))
                    }
                }
                .frame(height: 2.5)
            }
            .allowsHitTesting(false)
            .accessibilityLabel(bookDockText("显示翻页进度条"))
        }
    }

    private func progressFraction(for state: ReaderControls.AutoReadingState, at date: Date) -> Double {
        if state.status == .paused {
            guard let duration = state.stepDuration, duration > 0, let remaining = state.stepRemaining else {
                return 0
            }
            return min(1, max(0, (duration - remaining) / duration))
        }
        guard state.status == .running,
              let startedAt = state.stepStartedAt,
              let duration = state.stepDuration,
              duration > 0 else {
            return 0
        }
        let nowMs = date.timeIntervalSince1970 * 1_000
        let elapsed = nowMs - startedAt
        return min(1, max(0, elapsed / max(1, duration)))
    }
}

struct ReaderAutoReadingPill: View {
    let state: ReaderControls.AutoReadingState
    let onTogglePause: () -> Void
    let onOpenSettings: () -> Void
    let onStop: () -> Void

    private var isRunning: Bool {
        state.status == .running
    }

    var body: some View {
        HStack(spacing: 4) {
            Button(action: onTogglePause) {
                HStack(spacing: 6) {
                    Image(systemName: isRunning ? "pause.fill" : "play.fill")
                        .font(.caption.weight(.semibold))
                    Text(isRunning ? bookDockText("自动阅读中") : bookDockText("已暂停"))
                        .font(.caption.weight(.medium))
                        .lineLimit(1)
                }
                .padding(.leading, 12)
                .padding(.trailing, 8)
                .frame(height: 36)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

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
            .accessibilityLabel(bookDockText("自动阅读"))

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

struct ReaderAutoReadingSheet: View {
    let isScrolling: Bool
    let state: ReaderControls.AutoReadingState?
    @Binding var preferences: ReaderAutoReadingPreferences
    let onStart: () -> Void
    let onPause: () -> Void
    let onResume: () -> Void
    let onStop: () -> Void
    let onConfigure: (ReaderControls.AutoReadingMode, Int) -> Void

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dismiss) private var dismiss

    private var status: ReaderControls.AutoReadingState.Status {
        state?.status ?? .idle
    }

    private var isActive: Bool {
        status == .running || status == .paused
    }

    private var effectiveMode: ReaderControls.AutoReadingMode {
        isScrolling ? preferences.mode : .timed
    }

    private var showsProgressBarToggle: Bool {
        !(isScrolling && effectiveMode == .smooth)
    }

    private var primaryTitle: String {
        switch status {
        case .running: return bookDockText("暂停")
        case .paused: return bookDockText("继续")
        case .idle: return bookDockText("开始自动阅读")
        }
    }

    private var primaryIcon: String {
        status == .running ? "pause.fill" : "play.fill"
    }

    private var fittedDetentHeight: CGFloat {
        var height: CGFloat = 256
        if isScrolling { height += 52 }
        if showsProgressBarToggle { height += 44 }
        if state?.errorMessage != nil { height += 36 }
        return height
    }

    private var panelBackground: Color { readerPanelBackground(for: colorScheme) }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    if isScrolling {
                        Picker(bookDockText("模式"), selection: Binding(
                            get: { preferences.mode },
                            set: { next in
                                preferences.mode = next
                                onConfigure(next, preferences.speed)
                            }
                        )) {
                            Text(bookDockText("平滑滚动")).tag(ReaderControls.AutoReadingMode.smooth)
                            Text(bookDockText("定时翻页")).tag(ReaderControls.AutoReadingMode.timed)
                        }
                        .pickerStyle(.segmented)
                    }

                    ReaderStepperSliderRow(
                        title: bookDockText("速度"),
                        valueLabel: "\(preferences.speed)",
                        value: Binding(get: { Double(preferences.speed) }, set: { setSpeed(Int($0.rounded())) }),
                        range: 1...100,
                        step: 1,
                        increment: 5,
                        decreaseLabel: bookDockText("减慢速度"),
                        increaseLabel: bookDockText("加快速度")
                    )

                    if showsProgressBarToggle {
                        Toggle(bookDockText("显示翻页进度条"), isOn: Binding(
                            get: { preferences.showProgressBar },
                            set: { next in
                                preferences.showProgressBar = next
                            }
                        ))
                        .tint(nil as Color?)
                    }
                } footer: {
                    if let error = state?.errorMessage {
                        Text(error)
                            .foregroundStyle(.red)
                    }
                }
            }
            .scrollContentBackground(.hidden)
            .background(panelBackground)
            .scrollBounceBehavior(.basedOnSize)
            .safeAreaInset(edge: .bottom, spacing: 0) {
                transportBar
            }
            .navigationTitle(bookDockText("自动阅读"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("完成")) {
                        dismiss()
                    }
                }
            }
        }
        .presentationBackground(panelBackground)
        .presentationDetents([.height(fittedDetentHeight), .large])
        .presentationDragIndicator(.visible)
        .presentationBackgroundInteraction(.enabled(upThrough: .height(fittedDetentHeight)))
    }

    private var transportBar: some View {
        ReaderTransportBar(
            title: primaryTitle,
            icon: primaryIcon,
            background: panelBackground,
            onPrimary: handlePrimaryAction,
            onStop: isActive ? onStop : nil
        )
    }

    private func setSpeed(_ next: Int) {
        let clamped = min(100, max(1, next))
        guard clamped != preferences.speed else { return }
        preferences.speed = clamped
        onConfigure(effectiveMode, clamped)
    }

    private func handlePrimaryAction() {
        switch status {
        case .running:
            onPause()
        case .paused:
            onResume()
            dismiss()
        case .idle:
            onStart()
            dismiss()
        }
    }
}

private struct AutoReadingPreviewPage: View {
    var body: some View {
        ZStack(alignment: .topLeading) {
            ReaderAppearance.Palette.paper.swatchColor
                .ignoresSafeArea()
            VStack(alignment: .leading, spacing: 14) {
                Text("第一章 科学边界")
                    .font(.title3.bold())
                Text("汪淼觉得，科学边界的聚会比他预想的还要安静。窗外的暮色顺着百叶窗缝隙落进房间，茶杯里的热气缓缓升起。")
                    .font(.body)
                    .lineSpacing(8)
            }
            .foregroundStyle(ReaderAppearance.Palette.paper.inkColor)
            .padding(.horizontal, 20)
            .padding(.top, 64)
        }
    }
}

#Preview("Sheet - Idle") {
    @Previewable @State var prefs = ReaderAutoReadingPreferences(mode: .smooth, speed: 45, showProgressBar: true)
    AutoReadingPreviewPage()
        .sheet(isPresented: .constant(true)) {
            ReaderAutoReadingSheet(
                isScrolling: true,
                state: nil,
                preferences: $prefs,
                onStart: {},
                onPause: {},
                onResume: {},
                onStop: {},
                onConfigure: { _, _ in }
            )
        }
}

#Preview("Sheet - Running") {
    @Previewable @State var prefs = ReaderAutoReadingPreferences(mode: .timed, speed: 60, showProgressBar: true)
    AutoReadingPreviewPage()
        .sheet(isPresented: .constant(true)) {
            ReaderAutoReadingSheet(
                isScrolling: false,
                state: ReaderControls.AutoReadingState(
                    status: .running,
                    mode: .timed,
                    speed: 60,
                    error: nil,
                    stepStartedAt: Date.now.timeIntervalSince1970 * 1_000,
                    stepDuration: 8_000,
                    stepRemaining: 5_000
                ),
                preferences: $prefs,
                onStart: {},
                onPause: {},
                onResume: {},
                onStop: {},
                onConfigure: { _, _ in }
            )
        }
}

#Preview("Auto Reading - Reader Controls") {
    @Previewable @State var status: ReaderControls.AutoReadingState.Status = .idle
    @Previewable @State var showingSettings = false
    @Previewable @State var preferences = ReaderAutoReadingPreferences()

    let state = ReaderControls.AutoReadingState(
        status: status,
        mode: .timed,
        speed: preferences.speed,
        error: nil,
        stepStartedAt: status == .running ? Date.now.timeIntervalSince1970 * 1_000 : nil,
        stepDuration: status == .idle ? nil : 8_000,
        stepRemaining: status == .paused ? 5_000 : nil
    )
    return ZStack {
        AutoReadingPreviewPage()
        VStack {
            ReaderAutoReadingProgressBar(
                state: state,
                isScrolling: false,
                enabled: preferences.showProgressBar
            )
            ReaderTopBar(
                busy: false,
                timerRunning: false,
                timerLocked: false,
                canBookmark: true,
                autoReadingStatus: status,
                onClose: {},
                onBookmark: {},
                onToggleTimer: {},
                onAutoReading: { status = status == .idle ? .running : .idle }
            )
            Spacer()
            if status != .idle {
                HStack {
                    Spacer()
                    ReaderAutoReadingPill(
                        state: state,
                        onTogglePause: { status = status == .running ? .paused : .running },
                        onOpenSettings: { showingSettings = true },
                        onStop: { status = .idle }
                    )
                }
                .padding(.trailing, 16)
                .padding(.bottom, 24)
            }
        }
    }
    .sheet(isPresented: $showingSettings) {
        ReaderAutoReadingSheet(
            isScrolling: false,
            state: state,
            preferences: $preferences,
            onStart: { status = .running },
            onPause: { status = .paused },
            onResume: { status = .running },
            onStop: { status = .idle },
            onConfigure: { _, _ in }
        )
    }
}

struct ReaderStepperSliderRow: View {
    let title: String
    let valueLabel: String
    @Binding var value: Double
    let range: ClosedRange<Double>
    let step: Double
    let increment: Double
    let decreaseLabel: String
    let increaseLabel: String

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text(title)
                Spacer()
                Text(valueLabel)
                    .font(.subheadline.monospacedDigit())
                    .foregroundStyle(.secondary)
            }
            HStack(spacing: 10) {
                Button {
                    value = max(range.lowerBound, value - increment)
                } label: {
                    Image(systemName: "minus.circle").font(.title3)
                }
                .buttonStyle(.borderless)
                .disabled(value <= range.lowerBound)
                .accessibilityLabel(decreaseLabel)

                Slider(value: $value, in: range, step: step)
                    .accessibilityLabel(title)

                Button {
                    value = min(range.upperBound, value + increment)
                } label: {
                    Image(systemName: "plus.circle").font(.title3)
                }
                .buttonStyle(.borderless)
                .disabled(value >= range.upperBound)
                .accessibilityLabel(increaseLabel)
            }
        }
        .padding(.vertical, 2)
    }
}

struct ReaderTransportBar: View {
    let title: String
    let icon: String
    var loading = false
    var disabled = false
    let background: Color
    let onPrimary: () -> Void
    let onStop: (() -> Void)?

    var body: some View {
        HStack(spacing: 10) {
            Button(action: onPrimary) {
                HStack(spacing: 8) {
                    if loading {
                        ProgressView().controlSize(.small)
                    } else {
                        Image(systemName: icon)
                    }
                    Text(title)
                }
                .font(.subheadline.weight(.semibold))
                .frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent)
            .controlSize(.large)
            .disabled(disabled)

            if let onStop {
                Button(action: onStop) {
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
        .background(background)
    }
}
