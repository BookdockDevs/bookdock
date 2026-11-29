import SwiftUI

struct DirectorySortSettingsView: View {
    @Bindable var model: AppModel
    @State private var savingModule = false

    var body: some View {
        let enabledModules = model.enabledDirectoryModules
        List {
            Section(bookDockText("显示模块")) {
                ForEach(DirectoryKind.allCases, id: \.self) { kind in
                    let isEnabled = model.isDirectoryModuleEnabled(kind)
                    Toggle(kindTitle(kind), isOn: Binding(
                        get: { isEnabled },
                        set: { enabled in
                            updateModule(kind, enabled: enabled)
                        }
                    ))
                    .disabled(savingModule || (isEnabled && enabledModules.count <= 1))
                }
            }

            ForEach(enabledModules, id: \.self) { kind in
                let current = model.directorySort(kind)
                Section(kindTitle(kind)) {
                    Picker(bookDockText("排序方式"), selection: Binding(
                        get: { current.mode },
                        set: { mode in
                            let direction: DirectorySortPreference.Direction? = mode == .manual
                                ? nil
                                : (current.dir ?? defaultDirection(for: mode))
                            updateSort(DirectorySortPreference(mode: mode, dir: direction), for: kind)
                        }
                    )) {
                        ForEach(DirectorySortPreference.Mode.allCases, id: \.self) { mode in
                            Text(modeTitle(mode)).tag(mode)
                        }
                    }

                    if current.mode != .manual {
                        let dir = current.dir ?? defaultDirection(for: current.mode)
                        Picker(bookDockText("方向"), selection: Binding(
                            get: { dir },
                            set: { nextDir in
                                updateSort(DirectorySortPreference(mode: current.mode, dir: nextDir), for: kind)
                            }
                        )) {
                            Text(bookDockText("升序")).tag(DirectorySortPreference.Direction.asc)
                            Text(bookDockText("降序")).tag(DirectorySortPreference.Direction.desc)
                        }
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(bookDockText("藏书目录"))
        .navigationBarTitleDisplayMode(.inline)
    }

    private func kindTitle(_ kind: DirectoryKind) -> String {
        switch kind {
        case .shelf: bookDockText("书架")
        case .category: bookDockText("分类")
        case .tag: bookDockText("标签")
        }
    }

    private func modeTitle(_ mode: DirectorySortPreference.Mode) -> String {
        switch mode {
        case .manual: bookDockText("手动")
        case .name: bookDockText("名称")
        case .bookCount: bookDockText("书籍数量")
        case .recentlyAdded: bookDockText("添加时间")
        case .recentlyUpdated: bookDockText("更新时间")
        }
    }

    private func defaultDirection(for mode: DirectorySortPreference.Mode) -> DirectorySortPreference.Direction {
        switch mode {
        case .manual, .name: .asc
        case .bookCount, .recentlyAdded, .recentlyUpdated: .desc
        }
    }

    private func updateSort(_ choice: DirectorySortPreference, for kind: DirectoryKind) {
        Task {
            do {
                try await model.setDirectorySort(choice, kind: kind)
            } catch {
                model.alertMessage = error.localizedDescription
            }
        }
    }

    private func updateModule(_ kind: DirectoryKind, enabled: Bool) {
        guard !savingModule else { return }
        savingModule = true
        Task {
            defer { savingModule = false }
            do {
                try await model.setDirectoryModule(kind, enabled: enabled)
            } catch {
                model.alertMessage = error.localizedDescription
            }
        }
    }
}

#if DEBUG
#Preview("藏书目录") {
    NavigationStack {
        DirectorySortSettingsView(model: .preview())
    }
}
#endif
