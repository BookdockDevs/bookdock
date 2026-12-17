import SwiftUI

struct SelectionToolbarSettingsView: View {
    @State private var prefs: ReaderSelectionToolbarPreferences
    private let persists: Bool

    init(initialPreferences: ReaderSelectionToolbarPreferences? = nil) {
        if let initialPreferences {
            _prefs = State(initialValue: initialPreferences.normalized())
            persists = false
        } else {
            _prefs = State(initialValue: ReaderPreferencesStore.loadSelectionToolbarPreferences())
            persists = true
        }
    }

    private var visibleCount: Int {
        prefs.order.count - prefs.hidden.count
    }

    var body: some View {
        List {
            Section {
                ForEach(prefs.order) { action in
                    let isVisible = !prefs.hidden.contains(action)
                    let disableToggle = isVisible && visibleCount <= 1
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
                                setActionVisible(action, enabled: enabled)
                            }
                        ))
                        .labelsHidden()
                        .disabled(disableToggle)
                    }
                    .deleteDisabled(true)
                }
                .onMove(perform: moveActions)
            } footer: {
                Text(bookDockText("拖动右侧手柄可调整顺序，关闭开关可隐藏对应操作，至少保留一项。"))
            }
        }
        .listStyle(.insetGrouped)
        .environment(\.editMode, .constant(.active))
        .navigationTitle(bookDockText("选中文本工具"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button(bookDockText("重置")) {
                    updatePreferences(ReaderSelectionToolbarPreferences())
                }
                .disabled(prefs.isDefault)
            }
        }
    }

    private func setActionVisible(_ action: ReaderSelectionAction, enabled: Bool) {
        var next = prefs
        if enabled {
            next.hidden.remove(action)
        } else {
            guard visibleCount > 1 else { return }
            next.hidden.insert(action)
        }
        updatePreferences(next)
    }

    private func moveActions(from source: IndexSet, to destination: Int) {
        var next = prefs
        next.order.move(fromOffsets: source, toOffset: destination)
        updatePreferences(next)
    }

    private func updatePreferences(_ next: ReaderSelectionToolbarPreferences) {
        let normalized = next.normalized()
        prefs = normalized
        if persists {
            ReaderPreferencesStore.saveSelectionToolbarPreferences(normalized)
        }
    }
}

#Preview("Selection Toolbar – Default") {
    NavigationStack {
        SelectionToolbarSettingsView(initialPreferences: ReaderSelectionToolbarPreferences())
    }
}

#Preview("Selection Toolbar – Customized") {
    NavigationStack {
        SelectionToolbarSettingsView(
            initialPreferences: ReaderSelectionToolbarPreferences(
                order: [.dictionary, .translate, .highlight, .note, .copy, .search, .ai, .speak, .share, .replace],
                hidden: [.share, .replace]
            )
        )
    }
}
