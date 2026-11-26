import SwiftUI

struct DirectorySortSettingsView: View {
    @Bindable var model: AppModel

    var body: some View {
        List {
            ForEach(DirectoryKind.allCases, id: \.self) { kind in
                let current = model.directorySort(kind)
                Section(kindTitle(kind)) {
                    Picker(
                        bookDockText("排序方式"),
                        selection: Binding(
                            get: { current.mode },
                            set: { mode in
                                let direction: DirectorySortPreference.Direction? = mode == .manual
                                    ? nil
                                    : (current.dir ?? defaultDirection(for: mode))
                                updateSort(DirectorySortPreference(mode: mode, dir: direction), for: kind)
                            }
                        )
                    ) {
                        ForEach(DirectorySortPreference.Mode.allCases, id: \.self) { mode in
                            Text(modeTitle(mode)).tag(mode)
                        }
                    }

                    if current.mode != .manual {
                        Picker(
                            bookDockText("排序方向"),
                            selection: Binding(
                                get: { current.dir ?? defaultDirection(for: current.mode) },
                                set: { dir in
                                    updateSort(DirectorySortPreference(mode: current.mode, dir: dir), for: kind)
                                }
                            )
                        ) {
                            Text(bookDockText("升序")).tag(DirectorySortPreference.Direction.asc)
                            Text(bookDockText("降序")).tag(DirectorySortPreference.Direction.desc)
                        }
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(bookDockText("目录排序"))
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
        case .manual: bookDockText("手动排序")
        case .name: bookDockText("名称")
        case .bookCount: bookDockText("书籍数量")
        case .recentlyAdded: bookDockText("最近添加")
        case .recentlyUpdated: bookDockText("最近更新")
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
}

#if DEBUG
#Preview("目录排序") {
    NavigationStack {
        DirectorySortSettingsView(model: .preview())
    }
}
#endif
