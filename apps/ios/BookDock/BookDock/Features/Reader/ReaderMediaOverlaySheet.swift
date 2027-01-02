import SwiftUI

struct ReaderMediaOverlayPill: View {
    @ObservedObject var player: ReaderMediaOverlayPlayer
    @ObservedObject var sleepTimer: ReaderSleepTimer
    let onTogglePause: () -> Void
    let onOpenSettings: () -> Void
    let onStop: () -> Void

    private var label: String {
        if player.status == .loading { return bookDockText("正在加载音频…") }
        if player.status == .failed { return bookDockText("音频播放失败") }
        if sleepTimer.mode == .minutes && sleepTimer.remainingSeconds > 0 {
            return sleepTimer.formattedCountdown
        }
        if player.duration > 0 {
            return ReaderSystemMediaLabels.formatClock(player.currentTime)
        }
        return player.status == .playing ? bookDockText("随书音频") : bookDockText("已暂停")
    }

    var body: some View {
        HStack(spacing: 4) {
            Button(action: onTogglePause) {
                HStack(spacing: 6) {
                    if player.status == .loading {
                        ProgressView().controlSize(.mini)
                    } else {
                        Image(systemName: player.status == .failed ? "exclamationmark.circle" : (player.status == .playing ? "pause.fill" : "play.fill"))
                            .font(.caption.weight(.semibold))
                    }
                    Text(label)
                        .font(.caption.weight(.medium).monospacedDigit())
                        .lineLimit(1)
                }
                .padding(.leading, 12)
                .padding(.trailing, 8)
                .frame(height: 36)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(player.status == .loading)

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
            .accessibilityLabel(bookDockText("音频控制"))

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

struct ReaderPlaybackCollapsedCapsule: View {
    let isPlaying: Bool
    let isLoading: Bool
    let isMediaOverlay: Bool
    @ObservedObject var sleepTimer: ReaderSleepTimer
    let onTogglePause: () -> Void
    let onOpenSheet: () -> Void

    var body: some View {
        HStack(spacing: 2) {
            Button(action: onTogglePause) {
                Group {
                    if isLoading {
                        ProgressView().controlSize(.mini)
                    } else {
                        Image(systemName: isPlaying ? "pause.fill" : "play.fill")
                            .font(.caption.weight(.semibold))
                    }
                }
                .frame(width: 30, height: 34)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(isLoading)
            .accessibilityLabel(isPlaying ? bookDockText("暂停") : bookDockText("继续"))

            Button(action: onOpenSheet) {
                HStack(spacing: 4) {
                    Image(systemName: isMediaOverlay ? "headphones" : "waveform")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.secondary)
                    if let badge = sleepTimer.shortBadgeText {
                        Text(badge)
                            .font(.caption2.weight(.medium).monospacedDigit())
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
                .padding(.leading, 2)
                .padding(.trailing, 8)
                .frame(height: 34)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(bookDockText("展开播放控制"))
        }
        .padding(.horizontal, 4)
        .foregroundStyle(.primary)
        .readerGlass(in: Capsule())
    }
}

struct ReaderSleepTimerRow: View {
    @ObservedObject var sleepTimer: ReaderSleepTimer
    @State private var sheetOpen = false

    private var valueLabel: String {
        switch sleepTimer.mode {
        case .minutes where sleepTimer.remainingSeconds > 0:
            return String(format: bookDockText("%@ 后停止"), sleepTimer.formattedCountdown)
        case .endOfChapter where sleepTimer.remainingChapters > 1:
            return String(format: bookDockText("播完 %d 章"), sleepTimer.remainingChapters)
        case .endOfChapter where sleepTimer.remainingChapters == 1:
            return bookDockText("播完当前章")
        default:
            return bookDockText("关闭")
        }
    }

    var body: some View {
        Button {
            sheetOpen = true
        } label: {
            HStack {
                Text(bookDockText("定时关闭"))
                    .foregroundStyle(.primary)
                Spacer()
                Text(valueLabel)
                    .font(.subheadline.monospacedDigit())
                    .foregroundStyle(sleepTimer.isActive ? .primary : .secondary)
                Image(systemName: "chevron.right")
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(.tertiary)
            }
        }
        .sheet(isPresented: $sheetOpen) {
            ReaderSleepTimerSheet(sleepTimer: sleepTimer)
        }
    }
}

struct ReaderSleepTimerSheet: View {
    @ObservedObject var sleepTimer: ReaderSleepTimer
    @Environment(\.dismiss) private var dismiss
    @State private var showingCustom = false
    @State private var customHours = 0
    @State private var customMinutes = 30

    var body: some View {
        NavigationStack {
            if showingCustom {
                VStack(spacing: 16) {
                    HStack(spacing: 0) {
                        Picker(bookDockText("小时"), selection: $customHours) {
                            ForEach(0...12, id: \.self) { hour in
                                Text("\(hour) \(bookDockText("小时"))").tag(hour)
                            }
                        }
                        .pickerStyle(.wheel)
                        Picker(bookDockText("分钟"), selection: $customMinutes) {
                            ForEach(0...59, id: \.self) { minute in
                                Text(String(format: "%02d %@", minute, bookDockText("分钟"))).tag(minute)
                            }
                        }
                        .pickerStyle(.wheel)
                    }
                    .frame(height: 180)

                    HStack(spacing: 12) {
                        Button(bookDockText("取消")) {
                            showingCustom = false
                        }
                        .frame(maxWidth: .infinity, minHeight: 44)
                        .background(.quaternary, in: Capsule())

                        let total = customHours * 60 + customMinutes
                        Button(bookDockText("确定")) {
                            if total > 0 {
                                sleepTimer.setMinutes(total)
                                dismiss()
                            }
                        }
                        .disabled(total == 0)
                        .frame(maxWidth: .infinity, minHeight: 44)
                        .foregroundStyle(.background)
                        .background(total > 0 ? Color.primary : Color.secondary.opacity(0.4), in: Capsule())
                    }
                    .buttonStyle(.plain)
                    .padding(.horizontal)
                }
                .navigationTitle(bookDockText("自定义时间"))
                .navigationBarTitleDisplayMode(.inline)
            } else {
                Form {
                    Section {
                        Toggle(bookDockText("定时关闭"), isOn: Binding(
                            get: { sleepTimer.isActive },
                            set: { enabled in
                                if enabled { sleepTimer.setMinutes(30) } else { sleepTimer.cancel() }
                            }
                        ))
                    }

                    Section(bookDockText("按章数")) {
                        HStack(spacing: 8) {
                            ForEach([1, 2, 3], id: \.self) { count in
                                let selected = sleepTimer.mode == .endOfChapter && sleepTimer.totalChapters == count
                                let title = count == 1 ? bookDockText("播完当前章") : String(format: bookDockText("播完 %d 章"), count)
                                Button {
                                    sleepTimer.setChapters(count)
                                    dismiss()
                                } label: {
                                    Text(title)
                                        .font(.footnote.weight(selected ? .semibold : .medium))
                                        .lineLimit(1)
                                        .frame(maxWidth: .infinity, minHeight: 36)
                                        .foregroundStyle(selected ? AnyShapeStyle(.background) : AnyShapeStyle(.primary))
                                        .background(selected ? Color.primary : Color.secondary.opacity(0.12), in: Capsule())
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }

                    Section(bookDockText("按时间（分钟）")) {
                        HStack(spacing: 8) {
                            ForEach([10, 15, 30, 60, 90], id: \.self) { minutes in
                                let selected = sleepTimer.mode == .minutes && sleepTimer.totalMinutes == minutes
                                Button {
                                    sleepTimer.setMinutes(minutes)
                                    dismiss()
                                } label: {
                                    Text("\(minutes)")
                                        .font(.footnote.weight(selected ? .semibold : .medium).monospacedDigit())
                                        .frame(maxWidth: .infinity, minHeight: 36)
                                        .foregroundStyle(selected ? AnyShapeStyle(.background) : AnyShapeStyle(.primary))
                                        .background(selected ? Color.primary : Color.secondary.opacity(0.12), in: Capsule())
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        Button {
                            let base = sleepTimer.mode == .minutes && sleepTimer.totalMinutes > 0 ? sleepTimer.totalMinutes : 30
                            customHours = min(12, base / 60)
                            customMinutes = base % 60
                            showingCustom = true
                        } label: {
                            Text(bookDockText("自定义"))
                                .frame(maxWidth: .infinity, alignment: .center)
                        }
                    }
                }
                .navigationTitle(bookDockText("定时关闭"))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .confirmationAction) {
                        Button(bookDockText("完成")) { dismiss() }
                    }
                }
            }
        }
        .presentationDetents([.medium])
    }
}

struct ReaderMediaOverlaySheet: View {
    @ObservedObject var player: ReaderMediaOverlayPlayer
    @ObservedObject var sleepTimer: ReaderSleepTimer
    let metadata: MediaOverlayMetadata
    @Environment(\.dismiss) private var dismiss
    @State private var isSeeking = false
    @State private var draftPosition: Double = 0

    private var displayPos: Double {
        isSeeking ? draftPosition : player.currentTime
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    VStack(spacing: 12) {
                        Slider(
                            value: Binding(
                                get: { player.duration > 0 ? min(player.duration, max(0, displayPos)) : 0 },
                                set: { val in
                                    isSeeking = true
                                    draftPosition = val
                                }
                            ),
                            in: 0...max(1, player.duration),
                            onEditingChanged: { editing in
                                isSeeking = editing
                                if !editing {
                                    player.seek(to: draftPosition)
                                }
                            }
                        )
                        .disabled(player.duration <= 0 || player.status == .loading)

                        HStack {
                            Text(ReaderSystemMediaLabels.formatClock(displayPos))
                            Spacer()
                            Text(ReaderSystemMediaLabels.formatClock(player.duration))
                        }
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)

                        HStack(spacing: 28) {
                            Button { player.previous() } label: {
                                Image(systemName: "backward.end.fill")
                                    .font(.title3)
                                    .frame(width: 44, height: 44)
                            }
                            .buttonStyle(.plain)

                            Button { player.toggle(from: metadata) } label: {
                                Group {
                                    if player.status == .loading {
                                        ProgressView()
                                    } else {
                                        Image(systemName: player.status == .playing ? "pause.fill" : "play.fill")
                                            .font(.title2)
                                    }
                                }
                                .frame(width: 54, height: 54)
                                .readerGlass(in: Circle())
                            }
                            .buttonStyle(.plain)
                            .disabled(player.status == .loading)

                            Button { player.next() } label: {
                                Image(systemName: "forward.end.fill")
                                    .font(.title3)
                                    .frame(width: 44, height: 44)
                            }
                            .buttonStyle(.plain)

                            if player.isActive {
                                Button {
                                    player.stop()
                                    dismiss()
                                } label: {
                                    Image(systemName: "stop.fill")
                                        .font(.body)
                                        .foregroundStyle(.secondary)
                                        .frame(width: 44, height: 44)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                    .padding(.vertical, 4)
                }

                Section {
                    HStack {
                        Text(bookDockText("播放倍速"))
                        Spacer()
                        Text(String(format: "%.1f×", player.rate))
                            .font(.subheadline.monospacedDigit())
                            .foregroundStyle(.secondary)
                        Stepper("", value: Binding(
                            get: { player.rate },
                            set: { player.setRate(($0 * 10).rounded() / 10) }
                        ), in: 0.5...2.0, step: 0.1)
                        .labelsHidden()
                    }
                    ReaderSleepTimerRow(sleepTimer: sleepTimer)
                }

                if let error = player.errorMessage, !error.isEmpty {
                    Section {
                        Text(error)
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                }
            }
            .navigationTitle(player.label.isEmpty ? bookDockText("随书音频") : player.label)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("完成")) { dismiss() }
                }
            }
        }
        .presentationDetents([.medium])
    }
}
