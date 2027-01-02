import SwiftUI

struct ReaderToolbarSettingsView: View {
    @State private var chromePrefs: ReaderChromePreferences
    @State private var selectionPrefs: ReaderSelectionToolbarPreferences
    private let persists: Bool
    private let onChromePreferencesChanged: (ReaderChromePreferences) -> Void

    init(
        initialChromePreferences: ReaderChromePreferences? = nil,
        initialSelectionPreferences: ReaderSelectionToolbarPreferences? = nil,
        onChromePreferencesChanged: @escaping (ReaderChromePreferences) -> Void = { _ in }
    ) {
        if initialChromePreferences != nil || initialSelectionPreferences != nil {
            _chromePrefs = State(initialValue: (initialChromePreferences ?? ReaderChromePreferences()).normalized())
            _selectionPrefs = State(initialValue: (initialSelectionPreferences ?? ReaderSelectionToolbarPreferences()).normalized())
            persists = false
        } else {
            _chromePrefs = State(initialValue: ReaderPreferencesStore.loadChromePreferences())
            _selectionPrefs = State(initialValue: ReaderPreferencesStore.loadSelectionToolbarPreferences())
            persists = true
        }
        self.onChromePreferencesChanged = onChromePreferencesChanged
    }

    private var visibleSelectionCount: Int {
        selectionPrefs.order.count - selectionPrefs.hidden.count
    }

    private var isAllDefault: Bool {
        let normalized = chromePrefs.normalized()
        let isToolbarDefault = normalized.topRightOrder == ReaderTopRightAction.defaultOrder
            && normalized.hiddenBottomTabs.isEmpty
            && normalized.showTimerPill
        return isToolbarDefault && selectionPrefs.isDefault
    }

    var body: some View {
        List {
            Section {
                ForEach(chromePrefs.topRightOrder) { action in
                    HStack(spacing: 12) {
                        Image(systemName: action.systemImage)
                            .font(.body)
                            .foregroundStyle(.primary)
                            .frame(width: 24)
                        Text(action.label)
                            .foregroundStyle(.primary)
                    }
                    .deleteDisabled(true)
                }
                .onMove(perform: moveTopRightActions)
            } header: {
                Text(bookDockText("右上角操作"))
            } footer: {
                Text(bookDockText("第一项显示在右上角，其余收进更多菜单。"))
            }

            Section {
                ForEach(ReaderOptionalBottomTab.displayOrder) { tab in
                    let isVisible = !chromePrefs.hiddenBottomTabs.contains(tab)
                    HStack(spacing: 12) {
                        Image(systemName: tab.systemImage)
                            .font(.body)
                            .foregroundStyle(isVisible ? .primary : .secondary)
                            .frame(width: 24)
                        Text(tab.label)
                            .foregroundStyle(isVisible ? .primary : .secondary)
                        Spacer()
                        Toggle(tab.label, isOn: Binding(
                            get: { isVisible },
                            set: { enabled in
                                setBottomTabVisible(tab, enabled: enabled)
                            }
                        ))
                        .labelsHidden()
                        .tint(nil as Color?)
                    }
                    .deleteDisabled(true)
                }
            } header: {
                Text(bookDockText("底栏按钮"))
            }

            Section {
                Toggle(bookDockText("手动计时胶囊"), isOn: Binding(
                    get: { chromePrefs.showTimerPill },
                    set: { enabled in
                        var next = chromePrefs
                        next.showTimerPill = enabled
                        updateChromePreferences(next)
                    }
                ))
                .tint(nil as Color?)
                .deleteDisabled(true)
            } header: {
                Text(bookDockText("浮动按钮"))
            } footer: {
                Text(bookDockText("计时运行中仍会显示。"))
            }

            Section {
                ForEach(selectionPrefs.order) { action in
                    let isVisible = !selectionPrefs.hidden.contains(action)
                    let disableToggle = isVisible && visibleSelectionCount <= 1
                    HStack(spacing: 12) {
                        Image(systemName: action.systemImage)
                            .font(.body)
                            .foregroundStyle(isVisible ? .primary : .secondary)
                            .frame(width: 24)
                        Text(action.label)
                            .foregroundStyle(isVisible ? .primary : .secondary)
                        Spacer()
                        Toggle(action.label, isOn: Binding(
                            get: { isVisible },
                            set: { enabled in
                                setSelectionActionVisible(action, enabled: enabled)
                            }
                        ))
                        .labelsHidden()
                        .tint(nil as Color?)
                        .disabled(disableToggle)
                    }
                    .deleteDisabled(true)
                }
                .onMove(perform: moveSelectionActions)
            } header: {
                Text(bookDockText("选中文本工具"))
            } footer: {
                Text(bookDockText("至少保留一项。"))
            }
        }
        .listStyle(.insetGrouped)
        .environment(\.editMode, .constant(.active))
        .navigationTitle(bookDockText("工具栏与操作"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button(bookDockText("重置")) {
                    var reset = chromePrefs
                    reset.topRightOrder = ReaderTopRightAction.defaultOrder
                    reset.hiddenBottomTabs = []
                    reset.showTimerPill = true
                    updateChromePreferences(reset)
                    updateSelectionPreferences(ReaderSelectionToolbarPreferences())
                }
                .disabled(isAllDefault)
            }
        }
    }

    private func moveTopRightActions(from source: IndexSet, to destination: Int) {
        var next = chromePrefs
        next.topRightOrder.move(fromOffsets: source, toOffset: destination)
        updateChromePreferences(next)
    }

    private func setBottomTabVisible(_ tab: ReaderOptionalBottomTab, enabled: Bool) {
        var next = chromePrefs
        if enabled {
            next.hiddenBottomTabs.remove(tab)
        } else {
            next.hiddenBottomTabs.insert(tab)
        }
        updateChromePreferences(next)
    }

    private func updateChromePreferences(_ next: ReaderChromePreferences) {
        let normalized = next.normalized()
        chromePrefs = normalized
        if persists {
            ReaderPreferencesStore.saveChromePreferences(normalized)
        }
        onChromePreferencesChanged(normalized)
    }

    private func setSelectionActionVisible(_ action: ReaderSelectionAction, enabled: Bool) {
        var next = selectionPrefs
        if enabled {
            next.hidden.remove(action)
        } else {
            guard visibleSelectionCount > 1 else { return }
            next.hidden.insert(action)
        }
        updateSelectionPreferences(next)
    }

    private func moveSelectionActions(from source: IndexSet, to destination: Int) {
        var next = selectionPrefs
        next.order.move(fromOffsets: source, toOffset: destination)
        updateSelectionPreferences(next)
    }

    private func updateSelectionPreferences(_ next: ReaderSelectionToolbarPreferences) {
        let normalized = next.normalized()
        selectionPrefs = normalized
        if persists {
            ReaderPreferencesStore.saveSelectionToolbarPreferences(normalized)
        }
    }
}

#Preview("Reader Toolbar – Default") {
    NavigationStack {
        ReaderToolbarSettingsView(
            initialChromePreferences: ReaderChromePreferences(),
            initialSelectionPreferences: ReaderSelectionToolbarPreferences()
        )
    }
}

#Preview("Reader Toolbar – Customized") {
    NavigationStack {
        ReaderToolbarSettingsView(
            initialChromePreferences: ReaderChromePreferences(
                topRightOrder: [.speech, .bookmark, .timer, .autoReading],
                hiddenBottomTabs: [.ai],
                showTimerPill: false
            ),
            initialSelectionPreferences: ReaderSelectionToolbarPreferences(
                order: [.dictionary, .translate, .highlight, .note, .copy, .search, .ai, .speak, .share, .replace],
                hidden: [.share, .replace]
            )
        )
    }
}

struct ReaderMoreSettingsView: View {
    @State private var manualGrace = ManualReadingDraft.graceMinutes
    @State private var automaticTimingEnabled: Bool
    @State private var chromePrefs: ReaderChromePreferences
    private let persists: Bool
    private let onAutomaticTimingChanged: (Bool) -> Void
    private let onChromePreferencesChanged: (ReaderChromePreferences) -> Void

    init(
        automaticTimingEnabled: Bool,
        initialChromePreferences: ReaderChromePreferences? = nil,
        onAutomaticTimingChanged: @escaping (Bool) -> Void = { _ in },
        onChromePreferencesChanged: @escaping (ReaderChromePreferences) -> Void = { _ in }
    ) {
        _automaticTimingEnabled = State(initialValue: automaticTimingEnabled)
        if let initialChromePreferences {
            _chromePrefs = State(initialValue: initialChromePreferences.normalized())
            persists = false
        } else {
            _chromePrefs = State(initialValue: ReaderPreferencesStore.loadChromePreferences())
            persists = true
        }
        self.onAutomaticTimingChanged = onAutomaticTimingChanged
        self.onChromePreferencesChanged = onChromePreferencesChanged
    }

    var body: some View {
        List {
            Section {
                Toggle(bookDockText("自动阅读计时"), isOn: Binding(
                    get: { automaticTimingEnabled },
                    set: { enabled in
                        automaticTimingEnabled = enabled
                        onAutomaticTimingChanged(enabled)
                    }
                ))
                .tint(nil as Color?)
                Picker(bookDockText("手动计时宽限期"), selection: $manualGrace) {
                    ForEach(ManualReadingDraft.choices, id: \.self) { minutes in
                        Text(bookDockText("\(minutes) 分钟")).tag(minutes)
                    }
                }
                .pickerStyle(.menu)
                .onChange(of: manualGrace) { _, value in
                    if persists { UserDefaults.standard.set(value, forKey: ManualReadingDraft.graceKey) }
                }
            } footer: {
                Text(bookDockText("离开阅读器后暂停计时，宽限期内返回可继续，超时自动保存。主动暂停不受此限制。"))
            }

            Section {
                Toggle(bookDockText("单手模式"), isOn: Binding(
                    get: { chromePrefs.singleHandMode },
                    set: { enabled in
                        var next = chromePrefs
                        next.singleHandMode = enabled
                        updateChromePreferences(next)
                    }
                ))
                .tint(nil as Color?)
            } footer: {
                Text(bookDockText("点击左侧也可翻到下一页，仍可滑动返回上一页。"))
            }

            Section {
                Toggle(bookDockText("竖屏锁定"), isOn: Binding(
                    get: { chromePrefs.portraitLock },
                    set: { enabled in
                        var next = chromePrefs
                        next.portraitLock = enabled
                        updateChromePreferences(next)
                    }
                ))
                .tint(nil as Color?)
            } footer: {
                Text(bookDockText("仅在阅读器内锁定竖屏，退出后恢复系统旋转。"))
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(bookDockText("更多设置"))
        .navigationBarTitleDisplayMode(.inline)
    }

    private func updateChromePreferences(_ next: ReaderChromePreferences) {
        let normalized = next.normalized()
        chromePrefs = normalized
        if persists {
            ReaderPreferencesStore.saveChromePreferences(normalized)
        }
        onChromePreferencesChanged(normalized)
    }
}

#Preview("Reader More Settings") {
    NavigationStack {
        ReaderMoreSettingsView(
            automaticTimingEnabled: true,
            initialChromePreferences: ReaderChromePreferences()
        )
    }
}

#Preview("Reader More Settings – Enabled") {
    NavigationStack {
        ReaderMoreSettingsView(
            automaticTimingEnabled: true,
            initialChromePreferences: ReaderChromePreferences(
                singleHandMode: true,
                portraitLock: true
            )
        )
    }
}
