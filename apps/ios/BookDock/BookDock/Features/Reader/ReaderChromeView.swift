import SwiftUI

extension View {
    @ViewBuilder
    func readerGlass<S: InsettableShape>(in shape: S) -> some View {
        if #available(iOS 26.0, *) {
            self.glassEffect(.regular.interactive(), in: shape)
        } else {
            self
                .background(.ultraThinMaterial, in: shape)
                .overlay(
                    shape.strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
                )
                .shadow(color: .black.opacity(0.10), radius: 12, y: 4)
        }
    }
}

struct ReaderMarginalOverlay: View {
    let bookTitle: String
    let chapterTitle: String?
    let fraction: Double?
    let inkColor: Color

    private var progressLabel: String? {
        guard let fraction else { return nil }
        let percent = min(100, max(0, Int((fraction * 100).rounded())))
        return "\(percent)%"
    }

    var body: some View {
        VStack {
            HStack {
                Text(chapterTitle?.isEmpty == false ? chapterTitle! : bookTitle)
                    .lineLimit(1)
                Spacer()
            }
            .font(.caption2)
            .foregroundStyle(inkColor.opacity(0.45))
            .padding(.horizontal, 20)
            .padding(.top, 4)

            Spacer()

            HStack {
                if let progressLabel {
                    Text(progressLabel)
                        .monospacedDigit()
                }
                Spacer()
                Text(Date.now, format: .dateTime.hour().minute())
                    .monospacedDigit()
            }
            .font(.caption2)
            .foregroundStyle(inkColor.opacity(0.45))
            .padding(.horizontal, 20)
            .padding(.bottom, 4)
        }
        .allowsHitTesting(false)
    }
}

struct ReaderCloseButton: View {
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: "xmark")
                .font(.body.weight(.semibold))
                .frame(width: 44, height: 44)
                .contentShape(Circle())
        }
        .foregroundStyle(.primary)
        .readerGlass(in: Circle())
        .accessibilityLabel(bookDockText("关闭"))
    }
}

struct ReaderTopBar: View {
    let busy: Bool
    let timerRunning: Bool
    let timerLocked: Bool
    let canBookmark: Bool
    var bookmarkActive = false
    var autoReadingStatus: ReaderControls.AutoReadingState.Status = .idle
    var canAutoRead = true
    var speechState: ReaderSpeech.State = .idle
    var actionOrder: [ReaderTopRightAction] = ReaderTopRightAction.defaultOrder
    let onClose: () -> Void
    let onBookmark: () -> Void
    let onToggleTimer: () -> Void
    let onAutoReading: () -> Void
    var onSpeech: (() -> Void)? = nil

    private var autoReadingAction: (title: String, icon: String) {
        switch autoReadingStatus {
        case .idle: (bookDockText("自动阅读"), "play.circle")
        case .running, .paused: (bookDockText("停止自动阅读"), "stop.circle")
        }
    }

    private var speechAction: (title: String, icon: String) {
        switch speechState {
        case .idle: (bookDockText("朗读"), "speaker.wave.2")
        case .preparing, .playing, .paused: (bookDockText("停止朗读"), "stop.circle")
        case .failed: (bookDockText("重试朗读"), "arrow.clockwise")
        }
    }

    private var bookmarkTitle: String {
        bookDockText(bookmarkActive ? "移除书签" : "添加书签")
    }

    private var bookmarkIcon: String {
        bookmarkActive ? "bookmark.fill" : "bookmark"
    }

    private var timerTitle: String {
        // Intentional iOS adaptation: explicit start/stop label paired with
        // a confirmation dialog, instead of Web's click-to-save / long-press-to-discard hint.
        timerRunning ? bookDockText("结束计时") : bookDockText("开始计时")
    }

    private var resolvedActionOrder: [ReaderTopRightAction] {
        var seen = Set<ReaderTopRightAction>()
        let normalized = (actionOrder + ReaderTopRightAction.defaultOrder).filter { seen.insert($0).inserted }
        return normalized.filter { action in
            if action == .speech { return onSpeech != nil }
            return true
        }
    }

    var body: some View {
        let ordered = resolvedActionOrder
        let primaryAction = ordered.first
        let overflowActions = Array(ordered.dropFirst())

        HStack {
            ReaderCloseButton(action: onClose)
                .disabled(busy || timerLocked)

            Spacer()

            HStack(spacing: 2) {
                if let primaryAction {
                    topRightPrimaryButton(for: primaryAction)
                }

                if !overflowActions.isEmpty {
                    Menu {
                        ForEach(overflowActions) { action in
                            topRightMenuItem(for: action)
                        }
                    } label: {
                        Image(systemName: "ellipsis")
                            .font(.body.weight(.medium))
                            .frame(width: 42, height: 44)
                            .contentShape(Rectangle())
                    }
                    .accessibilityLabel(bookDockText("更多操作"))
                }
            }
            .padding(.horizontal, 4)
            .readerGlass(in: Capsule())
        }
        .foregroundStyle(.primary)
        .padding(.horizontal, 16)
        .padding(.top, 6)
    }

    @ViewBuilder
    private func topRightPrimaryButton(for action: ReaderTopRightAction) -> some View {
        switch action {
        case .bookmark:
            Button(action: onBookmark) {
                Image(systemName: bookmarkIcon)
                    .font(.body.weight(.medium))
                    .frame(width: 42, height: 44)
                    .contentShape(Rectangle())
            }
            .disabled(!canBookmark || busy)
            .accessibilityLabel(bookmarkTitle)
            .accessibilityAddTraits(bookmarkActive ? .isSelected : [])
        case .speech:
            Button {
                onSpeech?()
            } label: {
                Image(systemName: speechAction.icon)
                    .font(.body.weight(.medium))
                    .frame(width: 42, height: 44)
                    .contentShape(Rectangle())
            }
            .accessibilityLabel(speechAction.title)
        case .autoReading:
            Button(action: onAutoReading) {
                Image(systemName: autoReadingAction.icon)
                    .font(.body.weight(.medium))
                    .frame(width: 42, height: 44)
                    .contentShape(Rectangle())
            }
            .disabled(busy || !canAutoRead)
            .accessibilityLabel(autoReadingAction.title)
        case .timer:
            Button(action: onToggleTimer) {
                Image(systemName: "timer")
                    .font(.body.weight(.medium))
                    .foregroundStyle(timerRunning ? Color.accentColor : Color.primary)
                    .frame(width: 42, height: 44)
                    .contentShape(Rectangle())
            }
            .disabled(busy)
            .accessibilityLabel(timerTitle)
        }
    }

    @ViewBuilder
    private func topRightMenuItem(for action: ReaderTopRightAction) -> some View {
        switch action {
        case .bookmark:
            Button(action: onBookmark) {
                Label(bookmarkTitle, systemImage: bookmarkIcon)
            }
            .disabled(!canBookmark || busy)
        case .speech:
            if let onSpeech {
                Button(action: onSpeech) {
                    Label(speechAction.title, systemImage: speechAction.icon)
                }
            }
        case .autoReading:
            Button(action: onAutoReading) {
                Label(autoReadingAction.title, systemImage: autoReadingAction.icon)
            }
            .disabled(busy || !canAutoRead)
        case .timer:
            Button(action: onToggleTimer) {
                Label(timerTitle, systemImage: "timer")
            }
        }
    }
}

struct ReaderTimerPill: View {
    let timerRunning: Bool
    let timerPaused: Bool
    let timerStart: Date?
    let pausedElapsedSeconds: Int
    let busy: Bool
    let onStartTimer: () -> Void
    let onTogglePause: () -> Void
    let onStopTimer: () -> Void

    private func formattedClock(_ totalSeconds: Int) -> String {
        let clamped = max(0, totalSeconds)
        let hours = clamped / 3600
        let minutes = (clamped % 3600) / 60
        let seconds = clamped % 60
        if hours > 0 {
            return String(format: "%d:%02d:%02d", hours, minutes, seconds)
        }
        return String(format: "%02d:%02d", minutes, seconds)
    }

    var body: some View {
        Group {
            if timerRunning, let timerStart {
                HStack(spacing: 4) {
                    Button(action: onTogglePause) {
                        HStack(spacing: 6) {
                            Image(systemName: timerPaused ? "play.fill" : "pause.fill")
                                .font(.caption.weight(.semibold))
                            if timerPaused {
                                Text(formattedClock(pausedElapsedSeconds))
                                    .font(.caption.monospacedDigit().weight(.medium))
                                    .lineLimit(1)
                            } else {
                                Text(timerStart, style: .timer)
                                    .font(.caption.monospacedDigit().weight(.medium))
                                    .lineLimit(1)
                            }
                        }
                        .padding(.leading, 12)
                        .padding(.trailing, 8)
                        .frame(height: 36)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .disabled(busy)
                    .accessibilityLabel(timerPaused ? bookDockText("继续计时") : bookDockText("暂停计时"))

                    Divider()
                        .frame(height: 16)
                        .opacity(0.3)

                    Button(action: onStopTimer) {
                        Image(systemName: "stop.fill")
                            .font(.caption.weight(.semibold))
                            .frame(width: 32, height: 36)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .disabled(busy)
                    .padding(.trailing, 4)
                    .accessibilityLabel(bookDockText("结束计时"))
                }
                .foregroundStyle(.primary)
                .readerGlass(in: Capsule())
            } else {
                Button(action: onStartTimer) {
                    Image(systemName: "timer")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.primary)
                        .frame(width: 40, height: 40)
                        .contentShape(Circle())
                        .readerGlass(in: Circle())
                }
                .buttonStyle(.plain)
                .disabled(busy)
                .accessibilityLabel(bookDockText("开始计时"))
            }
        }
    }
}

struct ReaderHistoryPill: View {
    let canGoBack: Bool
    let canGoForward: Bool
    let busy: Bool
    let onGoBack: () -> Void
    let onGoForward: () -> Void

    var body: some View {
        HStack(spacing: 0) {
            Button(action: onGoBack) {
                Image(systemName: "chevron.backward")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(canGoBack ? .primary : .tertiary)
                    .frame(width: 36, height: 36)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(!canGoBack || busy)
            .accessibilityLabel(bookDockText("返回"))

            Divider()
                .frame(height: 16)
                .opacity(0.3)

            Button(action: onGoForward) {
                Image(systemName: "chevron.forward")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(canGoForward ? .primary : .tertiary)
                    .frame(width: 36, height: 36)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(!canGoForward || busy)
            .accessibilityLabel(bookDockText("前进"))
        }
        .padding(.horizontal, 4)
        .frame(height: 36)
        .readerGlass(in: Capsule())
    }
}

struct ReaderBottomBar: View {
    let canOpenContents: Bool
    var hiddenTabs: Set<ReaderOptionalBottomTab> = []
    let onContents: () -> Void
    let onNotes: () -> Void
    let onData: () -> Void
    let onAppearance: () -> Void
    var onAI: (() -> Void)? = nil

    var body: some View {
        HStack(spacing: 0) {
            tabButton(
                systemImage: "list.bullet",
                label: bookDockText("目录"),
                disabled: !canOpenContents,
                action: onContents
            )

            if !hiddenTabs.contains(.notes) {
                tabButton(
                    systemImage: "highlighter",
                    label: bookDockText("笔记"),
                    disabled: false,
                    action: onNotes
                )
            }

            if !hiddenTabs.contains(.data) {
                tabButton(
                    systemImage: "chart.bar",
                    label: bookDockText("数据"),
                    disabled: false,
                    action: onData
                )
            }

            if let onAI, !hiddenTabs.contains(.ai) {
                tabButton(
                    systemImage: "sparkles",
                    label: bookDockText("AI"),
                    disabled: false,
                    action: onAI
                )
            }

            // Intentional iOS adaptation: labeled "排版" instead of Web's "阅读设置"
            // to distinguish from the app-level "设置" tab.
            tabButton(
                systemImage: "textformat.size",
                label: bookDockText("排版"),
                disabled: false,
                action: onAppearance
            )
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 6)
        .readerGlass(in: Capsule())
        .padding(.horizontal, 28)
        .padding(.bottom, 6)
    }

    private func tabButton(
        systemImage: String,
        label: String,
        disabled: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            Image(systemName: systemImage)
                .font(.title3)
                .frame(maxWidth: .infinity)
                .frame(height: 44)
                .contentShape(Rectangle())
        }
        .foregroundStyle(disabled ? Color.secondary.opacity(0.4) : Color.primary)
        .disabled(disabled)
        .accessibilityLabel(label)
    }
}

struct ReaderSearchNavigationBar: View {
    let index: Int
    let count: Int
    var navigating = false
    let onPrevious: () -> Void
    let onNext: () -> Void
    let onResults: () -> Void
    let onCollapse: () -> Void

    var body: some View {
        HStack(spacing: 0) {
            button("chevron.left", label: "上一个搜索结果", action: onPrevious)
                .disabled(count < 2 || navigating)
            Button(action: onResults) {
                Text("\(index + 1)/\(count)")
                    .font(.subheadline.monospacedDigit())
                    .padding(.horizontal, 8)
                    .frame(minHeight: 38)
                    .contentShape(Rectangle())
            }
            .accessibilityLabel(bookDockText("搜索结果"))
            .accessibilityValue(Text("\(index + 1)/\(count)"))
            button("chevron.right", label: "下一个搜索结果", action: onNext)
                .disabled(count < 2 || navigating)
            Divider()
                .frame(height: 16)
                .padding(.horizontal, 2)
            Button(action: onCollapse) {
                Image(systemName: "xmark")
                    .font(.footnote.weight(.semibold))
                    .frame(width: 34, height: 38)
                    .contentShape(Rectangle())
            }
            .accessibilityLabel(bookDockText("关闭搜索"))
        }
        .buttonStyle(.plain)
        .padding(.horizontal, 6)
        .padding(.vertical, 2)
        .readerGlass(in: Capsule())
        .padding(.bottom, 18)
    }

    private func button(_ icon: String, label: String.LocalizationValue, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: icon)
                .font(.subheadline.weight(.semibold))
                .frame(width: 36, height: 38)
                .contentShape(Rectangle())
        }
        .accessibilityLabel(bookDockText(label))
    }
}

private struct SelectionBubbleSizeKey: PreferenceKey {
    static var defaultValue: CGSize = .zero
    static func reduce(value: inout CGSize, nextValue: () -> CGSize) {
        value = nextValue()
    }
}

struct ReaderSelectionBubble: View {
    let rect: CGRect?
    var geometry: ReaderControls.SelectionGeometry? = nil
    let busy: Bool
    var existingMark: ReaderMark? = nil
    var initialShowStyleBar = false
    var toolbarPreferences: ReaderSelectionToolbarPreferences = ReaderPreferencesStore.loadSelectionToolbarPreferences()
    let onHighlight: (ReaderHighlightStyle, ReaderHighlightColor) -> Void
    let onDelete: (() -> Void)?
    let onNote: () -> Void
    let onCopy: () -> Void
    let onSearch: (() -> Void)?
    let onDictionary: (() -> Void)?
    let onTranslate: (() -> Void)?
    let onAskAI: (() -> Void)?
    let onSpeak: (() -> Void)?
    let onReplace: (() -> Void)?
    let onShare: (() -> Void)?

    @State private var showStyleBar: Bool
    @State private var memory: ReaderHighlightMemory
    @State private var draftStyle: ReaderHighlightStyle
    @State private var draftColor: ReaderHighlightColor
    @State private var bubbleSize: CGSize = .zero

    private var showsStyleBar: Bool { showStyleBar || existingMark != nil }

    private var selectedStyle: ReaderHighlightStyle {
        existingMark.flatMap { ReaderHighlightStyle(rawValue: $0.style) } ?? draftStyle
    }

    private var selectedColor: ReaderHighlightColor {
        existingMark.flatMap { ReaderHighlightColor(rawValue: $0.color) } ?? draftColor
    }

    init(
        rect: CGRect?,
        geometry: ReaderControls.SelectionGeometry? = nil,
        busy: Bool,
        existingMark: ReaderMark? = nil,
        initialShowStyleBar: Bool = false,
        toolbarPreferences: ReaderSelectionToolbarPreferences = ReaderPreferencesStore.loadSelectionToolbarPreferences(),
        onHighlight: @escaping (ReaderHighlightStyle, ReaderHighlightColor) -> Void,
        onDelete: (() -> Void)? = nil,
        onNote: @escaping () -> Void,
        onCopy: @escaping () -> Void,
        onSearch: (() -> Void)? = nil,
        onDictionary: (() -> Void)? = nil,
        onTranslate: (() -> Void)? = nil,
        onAskAI: (() -> Void)? = nil,
        onSpeak: (() -> Void)? = nil,
        onReplace: (() -> Void)? = nil,
        onShare: (() -> Void)? = nil
    ) {
        self.rect = rect
        self.geometry = geometry
        self.busy = busy
        self.existingMark = existingMark
        self.initialShowStyleBar = initialShowStyleBar
        self.toolbarPreferences = toolbarPreferences.normalized()
        self.onHighlight = onHighlight
        self.onDelete = onDelete
        self.onNote = onNote
        self.onCopy = onCopy
        self.onSearch = onSearch
        self.onDictionary = onDictionary
        self.onTranslate = onTranslate
        self.onAskAI = onAskAI
        self.onSpeak = onSpeak
        self.onReplace = onReplace
        self.onShare = onShare
        let loaded = ReaderPreferencesStore.loadHighlightMemory()
        _showStyleBar = State(initialValue: initialShowStyleBar || existingMark != nil)
        _memory = State(initialValue: loaded)
        _draftStyle = State(initialValue: loaded.style)
        _draftColor = State(initialValue: loaded.color(for: loaded.style))
    }

    var body: some View {
        GeometryReader { geo in
            let horizontalMargin: CGFloat = 16
            let maxWidth = max(0, geo.size.width - horizontalMargin * 2)
            let placement = resolvedPlacement(
                in: geo.size,
                safeAreaInsets: geo.safeAreaInsets,
                maxWidth: maxWidth,
                horizontalMargin: horizontalMargin
            )
            ZStack(alignment: .topLeading) {
                VStack(spacing: 8) {
                    if placement.placedBelow {
                        fittedBubbleContent(maxWidth: maxWidth)
                        if showsStyleBar {
                            fittedStyleBarContent(maxWidth: maxWidth)
                                .transition(.scale(scale: 0.92).combined(with: .opacity))
                        }
                    } else {
                        if showsStyleBar {
                            fittedStyleBarContent(maxWidth: maxWidth)
                                .transition(.scale(scale: 0.92).combined(with: .opacity))
                        }
                        fittedBubbleContent(maxWidth: maxWidth)
                    }
                }
                .background {
                    GeometryReader { proxy in
                        Color.clear.preference(key: SelectionBubbleSizeKey.self, value: proxy.size)
                    }
                }
                .onPreferenceChange(SelectionBubbleSizeKey.self) { newSize in
                    if newSize != .zero {
                        bubbleSize = newSize
                    }
                }
                .animation(.snappy(duration: 0.18), value: showsStyleBar)
                .offset(x: placement.origin.x, y: placement.origin.y)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        }
    }

    private struct BubbleAction: Identifiable {
        let id: String
        let systemImage: String
        let label: String.LocalizationValue
        var tint: Color = .primary
        var active: Bool = false
        var role: ButtonRole? = nil
        let perform: () -> Void
    }

    private var availableActions: [BubbleAction] {
        let prefs = toolbarPreferences.normalized()
        var items: [BubbleAction] = []
        var includedDelete = false

        for action in prefs.order {
            if action == .highlight, existingMark != nil, let onDelete {
                if !prefs.hidden.contains(.highlight) {
                    includedDelete = true
                    items.append(BubbleAction(
                        id: "delete",
                        systemImage: "trash",
                        label: "删除划线",
                        tint: .red,
                        role: .destructive,
                        perform: onDelete
                    ))
                }
                continue
            }
            guard !prefs.hidden.contains(action) else { continue }
            switch action {
            case .highlight:
                items.append(BubbleAction(
                    id: "highlight",
                    systemImage: "highlighter",
                    label: "划线",
                    tint: showsStyleBar ? Color.accentColor : .primary,
                    active: showsStyleBar
                ) {
                    showStyleBar = true
                    commitHighlight(style: selectedStyle, color: selectedColor)
                })
            case .note:
                items.append(BubbleAction(id: "note", systemImage: "lightbulb", label: "想法", perform: onNote))
            case .copy:
                items.append(BubbleAction(id: "copy", systemImage: "doc.on.doc", label: "复制", perform: onCopy))
            case .dictionary:
                if let onDictionary {
                    items.append(BubbleAction(id: "dictionary", systemImage: "book.closed", label: "词典", perform: onDictionary))
                }
            case .translate:
                if let onTranslate {
                    items.append(BubbleAction(id: "translate", systemImage: "character.bubble", label: "翻译", perform: onTranslate))
                }
            case .search:
                if let onSearch {
                    items.append(BubbleAction(id: "search", systemImage: "magnifyingglass", label: "搜索", perform: onSearch))
                }
            case .ai:
                if let onAskAI {
                    items.append(BubbleAction(id: "ai", systemImage: "sparkles", label: "AI", perform: onAskAI))
                }
            case .speak:
                if let onSpeak {
                    items.append(BubbleAction(id: "speak", systemImage: "speaker.wave.2", label: "朗读", perform: onSpeak))
                }
            case .share:
                if let onShare {
                    items.append(BubbleAction(id: "share", systemImage: "square.and.arrow.up", label: "分享", perform: onShare))
                }
            case .replace:
                if let onReplace {
                    items.append(BubbleAction(id: "replace", systemImage: "arrow.left.arrow.right", label: "替换", perform: onReplace))
                }
            }
        }

        if existingMark != nil, !includedDelete, let onDelete {
            items.insert(BubbleAction(
                id: "delete",
                systemImage: "trash",
                label: "删除划线",
                tint: .red,
                role: .destructive,
                perform: onDelete
            ), at: 0)
        }

        if items.isEmpty {
            items.append(BubbleAction(id: "copy", systemImage: "doc.on.doc", label: "复制", perform: onCopy))
        }
        return items
    }

    private func partitionedActions(maxWidth: CGFloat) -> (visible: [BubbleAction], overflow: [BubbleAction]) {
        let actions = availableActions
        let buttonWidth: CGFloat = 34
        let spacing: CGFloat = 2
        let horizontalPadding: CGFloat = 12
        let maxButtons = max(1, Int(floor((maxWidth - horizontalPadding + spacing) / (buttonWidth + spacing))))
        if actions.count <= maxButtons {
            return (actions, [])
        }
        let visibleCount = max(1, maxButtons - 1)
        return (Array(actions.prefix(visibleCount)), Array(actions.dropFirst(visibleCount)))
    }

    @ViewBuilder
    private func fittedBubbleContent(maxWidth: CGFloat) -> some View {
        let split = partitionedActions(maxWidth: maxWidth)
        HStack(spacing: 2) {
            ForEach(split.visible) { item in
                bubbleIconButton(
                    systemImage: item.systemImage,
                    label: item.label,
                    tint: item.tint,
                    active: item.active,
                    role: item.role,
                    action: item.perform
                )
            }
            if !split.overflow.isEmpty {
                Menu {
                    ForEach(split.overflow) { item in
                        Button(role: item.role, action: item.perform) {
                            Label(bookDockText(item.label), systemImage: item.systemImage)
                        }
                    }
                } label: {
                    Image(systemName: "ellipsis")
                        .font(.system(size: 15, weight: .medium))
                        .foregroundStyle(.primary)
                    .frame(width: 34, height: 34)
                    .contentShape(Circle())
                }
                .tint(.primary)
                .disabled(busy)
                .accessibilityLabel(bookDockText("更多操作"))
            }
        }
        .padding(.horizontal, 6)
        .padding(.vertical, 4)
        .readerGlass(in: Capsule())
    }

    @ViewBuilder
    private func fittedStyleBarContent(maxWidth: CGFloat) -> some View {
        ViewThatFits(in: .horizontal) {
            styleBarRow
            ScrollView(.horizontal, showsIndicators: false) {
                styleBarRow
            }
            .scrollBounceBehavior(.basedOnSize, axes: .horizontal)
            .frame(maxWidth: maxWidth)
        }
        .readerGlass(in: Capsule())
    }

    private func bubbleIconButton(
        systemImage: String,
        label: String.LocalizationValue,
        tint: Color = .primary,
        active: Bool = false,
        role: ButtonRole? = nil,
        action: @escaping () -> Void
    ) -> some View {
        Button(role: role, action: action) {
            Image(systemName: systemImage)
                .font(.system(size: 15, weight: .medium))
                .foregroundStyle(tint)
                .frame(width: 34, height: 34)
                .background(active ? Color.primary.opacity(0.10) : Color.clear, in: Circle())
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .disabled(busy)
        .accessibilityLabel(bookDockText(label))
    }

    private var styleBarRow: some View {
        HStack(spacing: 8) {
            HStack(spacing: 4) {
                ForEach(ReaderHighlightStyle.allCases) { style in
                    let active = selectedStyle == style
                    Button {
                        let color = memory.color(for: style)
                        if existingMark != nil {
                            commitHighlight(style: style, color: color)
                        } else {
                            draftStyle = style
                            draftColor = color
                        }
                    } label: {
                        HighlightStyleGlyph(style: style, color: selectedColor.color)
                            .frame(width: 30, height: 30)
                            .background(
                                active ? Color.primary.opacity(0.12) : Color.clear,
                                in: Circle()
                            )
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(style.label)
                    .accessibilityAddTraits(active ? .isSelected : [])
                    .disabled(busy)
                }
            }

            Divider()
                .frame(height: 18)

            HStack(spacing: 6) {
                ForEach(ReaderHighlightColor.allCases) { item in
                    let active = selectedColor == item
                    Button {
                        commitHighlight(style: selectedStyle, color: item)
                    } label: {
                        Circle()
                            .fill(item.color)
                            .frame(width: 20, height: 20)
                            .padding(3)
                            .overlay(
                                Circle()
                                    .strokeBorder(active ? Color.primary.opacity(0.7) : Color.clear, lineWidth: 1.5)
                            )
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(item.label)
                    .accessibilityAddTraits(active ? .isSelected : [])
                    .disabled(busy)
                }
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 6)
    }

    private func commitHighlight(style: ReaderHighlightStyle, color: ReaderHighlightColor) {
        if existingMark == nil {
            draftStyle = style
            draftColor = color
        }
        var next = memory
        next.remember(style: style, color: color)
        memory = next
        ReaderPreferencesStore.saveHighlightMemory(next)
        onHighlight(style, color)
    }

    private func resolvedPlacement(
        in size: CGSize,
        safeAreaInsets: EdgeInsets,
        maxWidth: CGFloat,
        horizontalMargin: CGFloat
    ) -> (origin: CGPoint, placedBelow: Bool) {
        let split = partitionedActions(maxWidth: maxWidth)
        let slotCount = split.visible.count + (split.overflow.isEmpty ? 0 : 1)
        let estimatedWidth = min(maxWidth, CGFloat(slotCount) * 34 + CGFloat(max(0, slotCount - 1)) * 2 + 12)
        let bubbleWidth = min(maxWidth, max(bubbleSize.width, estimatedWidth))
        let bubbleHeight = bubbleSize.height > 0 ? bubbleSize.height : (showsStyleBar ? 92 : 42)
        let minX = horizontalMargin
        let maxX = max(minX, size.width - horizontalMargin - bubbleWidth)
        let safeTop: CGFloat = 52
        let safeBottom = max(safeTop + bubbleHeight, size.height - 24)

        let anchorRect = geometry?.boundingRect ?? rect
        guard let anchorRect, anchorRect.width > 0 || anchorRect.height > 0 else {
            let x = max(minX, min(maxX, (size.width - bubbleWidth) / 2))
            let y = max(safeTop, min(safeBottom - bubbleHeight, size.height * 0.42 - bubbleHeight / 2))
            return (CGPoint(x: x, y: y), false)
        }

        let localMinY = anchorRect.minY - safeAreaInsets.top
        let localMaxY = anchorRect.maxY - safeAreaInsets.top
        let horizontalAnchor = geometry?.focusRect.midX ?? anchorRect.midX
        let x = max(minX, min(maxX, horizontalAnchor - safeAreaInsets.leading - bubbleWidth / 2))

        // Native WKWebView selection highlights and grabber handles span the full CSS line box
        // rather than the tighter text rect; compensate by half-leading plus handle clearance.
        let halfLeading = geometry.map { max(0, ($0.lineHeight - $0.fontSize) / 2) } ?? 0
        let gap: CGFloat = if let geometry, !geometry.isNative {
            14
        } else {
            min(44, max(16, 16 + halfLeading + 6))
        }

        let aboveTop = localMinY - gap - bubbleHeight
        let belowTop = localMaxY + gap
        let preferBelow = geometry?.preferBelow ?? false

        if preferBelow {
            if belowTop + bubbleHeight <= safeBottom {
                return (CGPoint(x: x, y: belowTop), true)
            }
            if aboveTop >= safeTop {
                return (CGPoint(x: x, y: aboveTop), false)
            }
        } else {
            if aboveTop >= safeTop {
                return (CGPoint(x: x, y: aboveTop), false)
            }
            if belowTop + bubbleHeight <= safeBottom {
                return (CGPoint(x: x, y: belowTop), true)
            }
        }

        let spaceAbove = localMinY - safeTop
        let spaceBelow = safeBottom - localMaxY
        if spaceAbove >= spaceBelow {
            return (CGPoint(x: x, y: safeTop), false)
        }
        return (CGPoint(x: x, y: max(safeTop, safeBottom - bubbleHeight)), true)
    }
}

private struct HighlightStyleGlyph: View {
    let style: ReaderHighlightStyle
    let color: Color

    var body: some View {
        switch style {
        case .highlight:
            Text("A")
                .font(.caption.weight(.semibold))
                .foregroundStyle(.primary)
                .padding(.horizontal, 5)
                .padding(.vertical, 2)
                .background(color.opacity(0.32), in: RoundedRectangle(cornerRadius: 4, style: .continuous))
        case .underline:
            VStack(spacing: 1) {
                Text("A")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.primary)
                Capsule()
                    .fill(color)
                    .frame(width: 14, height: 2)
            }
        case .squiggly:
            VStack(spacing: 1) {
                Text("A")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.primary)
                SquigglyLineShape()
                    .stroke(color, style: StrokeStyle(lineWidth: 1.6, lineCap: .round, lineJoin: .round))
                    .frame(width: 15, height: 3.5)
            }
        }
    }
}

private struct SquigglyLineShape: Shape {
    func path(in rect: CGRect) -> Path {
        var path = Path()
        let waves = 3
        let step = rect.width / CGFloat(waves * 2)
        let midY = rect.midY
        path.move(to: CGPoint(x: 0, y: midY))
        for i in 0..<(waves * 2) {
            let x = CGFloat(i + 1) * step
            let controlX = CGFloat(i) * step + step * 0.5
            let controlY = i.isMultiple(of: 2) ? rect.minY : rect.maxY
            path.addQuadCurve(to: CGPoint(x: x, y: midY), control: CGPoint(x: controlX, y: controlY))
        }
        return path
    }
}

#if DEBUG
#Preview("正文搜索导航") {
    ReaderSearchNavigationBar(index: 2, count: 28, onPrevious: {}, onNext: {}, onResults: {}, onCollapse: {})
        .padding()
}

#Preview("阅读器悬浮栏") {
    ZStack {
        Color(red: 0.98, green: 0.96, blue: 0.90)
            .ignoresSafeArea()

        VStack(alignment: .leading, spacing: 14) {
            Text("第一章 科学边界")
                .font(.title3.bold())
            Text("汪淼觉得，科学边界的聚会比他预想的还要安静。窗外的暮色顺着百叶窗缝隙落进房间，茶杯里的热气缓缓升起。")
                .font(.body)
                .lineSpacing(6)
            Spacer()
        }
        .padding(.horizontal, 24)
        .padding(.top, 96)

        ReaderSelectionBubble(
            rect: CGRect(x: 80, y: 195, width: 220, height: 28),
            busy: false,
            initialShowStyleBar: true,
            onHighlight: { _, _ in },
            onNote: {},
            onCopy: {},
            onSearch: {},
            onDictionary: {},
            onTranslate: {},
            onAskAI: {},
            onReplace: {},
            onShare: {}
        )

        VStack(spacing: 10) {
            ReaderTopBar(
                busy: false,
                timerRunning: true,
                timerLocked: false,
                canBookmark: true,
                bookmarkActive: true,
                onClose: {},
                onBookmark: {},
                onToggleTimer: {},
                onAutoReading: {},
                onSpeech: {}
            )

            Spacer()

            HStack(spacing: 8) {
                ReaderHistoryPill(
                    canGoBack: true,
                    canGoForward: false,
                    busy: false,
                    onGoBack: {},
                    onGoForward: {}
                )
                Spacer()
                ReaderAutoReadingPill(
                    state: ReaderControls.AutoReadingState(
                        status: .running,
                        mode: .timed,
                        speed: 50,
                        error: nil,
                        stepStartedAt: Date.now.timeIntervalSince1970 * 1_000,
                        stepDuration: 8_000,
                        stepRemaining: 5_000
                    ),
                    onTogglePause: {},
                    onOpenSettings: {},
                    onStop: {}
                )
                ReaderTimerPill(
                    timerRunning: true,
                    timerPaused: false,
                    timerStart: Date().addingTimeInterval(-126),
                    pausedElapsedSeconds: 0,
                    busy: false,
                    onStartTimer: {},
                    onTogglePause: {},
                    onStopTimer: {}
                )
            }
            .padding(.trailing, 16)

            ReaderBottomBar(
                canOpenContents: true,
                onContents: {},
                onNotes: {},
                onData: {},
                onAppearance: {},
                onAI: {}
            )
        }
    }
}
#endif
