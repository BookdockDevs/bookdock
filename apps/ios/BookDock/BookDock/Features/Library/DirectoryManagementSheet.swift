import SwiftUI

struct DirectoryManagementSheet: View {
    let model: AppModel
    let kind: DirectoryKind
    let title: String
    let ordersItems: Bool
    let scope: DirectoryManagementScope

    @Environment(\.dismiss) private var dismiss
    @State private var rows: [DirectoryRow] = []
    @State private var groups: [DirectoryOrderGroup] = []
    @State private var selected: Set<Data> = []
    @State private var changedOrder = false
    @State private var saving = false
    @State private var confirmingClear = false
    @State private var errorMessage: String?

    private var selection: [DirectoryRow] { rows.filter { selected.contains($0.id) } }

    var body: some View {
        NavigationStack {
            Group {
                if ordersItems {
                    List {
                        ForEach($groups) { $group in
                            Section {
                                ForEach(group.rows) { row in rowLabel(row) }
                                    .onMove { from, to in
                                        group.rows.move(fromOffsets: from, toOffset: to)
                                        changedOrder = true
                                    }
                            } header: {
                                if let title = group.title { Text(title) }
                            }
                        }
                    }
                } else {
                    List(rows, selection: $selected) { row in
                        rowLabel(row).tag(row.id)
                    }
                }
            }
            .environment(\.editMode, .constant(.active))
            .listStyle(.insetGrouped)
            .disabled(saving)
            .overlay {
                if ordersItems ? groups.isEmpty : rows.isEmpty {
                    ContentUnavailableView(bookDockText("没有可管理的条目"), systemImage: "tray")
                }
            }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText(ordersItems ? "取消" : "完成")) { dismiss() }
                        .disabled(saving)
                }
                ToolbarItem(placement: .confirmationAction) {
                    if saving {
                        ProgressView()
                    } else if ordersItems {
                        Button(bookDockText("保存"), action: saveOrder)
                            .tint(.blue)
                            .disabled(!changedOrder)
                    } else {
                        batchMenu
                    }
                }
            }
            .confirmationDialog(clearTitle, isPresented: $confirmingClear, titleVisibility: .visible) {
                Button(clearTitle, role: .destructive) { apply(.clear) }
                Button(bookDockText("取消"), role: .cancel) {}
            } message: {
                Text(clearMessage)
            }
            .alert(bookDockText("目录操作"), isPresented: Binding(get: { errorMessage != nil }, set: {
                if !$0 { errorMessage = nil }
            })) {
                Button(bookDockText("好"), role: .cancel) {}
            } message: {
                Text(errorMessage ?? "")
            }
            .task { reload() }
        }
        .tint(.primary)
        .interactiveDismissDisabled(saving)
    }

    private var batchMenu: some View {
        Menu(bookDockText("操作")) {
            Button(bookDockText("全选")) { selected = Set(rows.map(\.id)) }
                .disabled(rows.isEmpty || selected.count == rows.count)
            if selection.contains(where: { !$0.pinned }) {
                Button(bookDockText("置顶")) { apply(.pin(true)) }
            }
            if selection.contains(where: \.pinned) {
                Button(bookDockText("取消置顶")) { apply(.pin(false)) }
            }
            if selection.contains(where: { !$0.hidden }) {
                Button(bookDockText("隐藏")) { apply(.hide(true)) }
            }
            if selection.contains(where: \.hidden) {
                Button(bookDockText("取消隐藏")) { apply(.hide(false)) }
            }
            if !selection.isEmpty {
                Button(clearTitle, role: .destructive) { confirmingClear = true }
            }
        }
    }

    private func rowLabel(_ row: DirectoryRow) -> some View {
        HStack {
            Text(row.title)
            Spacer()
            if case .shelf(let shelf) = row, scope.connection != nil, shelf.id.hasPrefix("device:") {
                Text(bookDockText("本机")).font(.caption).foregroundStyle(.secondary)
            }
            if row.pinned { Image(systemName: "pin.fill").accessibilityLabel(bookDockText("置顶")) }
            if row.hidden { Image(systemName: "eye.slash").accessibilityLabel(bookDockText("隐藏")) }
        }
    }

    private var clearTitle: String {
        kind == .shelf ? bookDockText("删除书架") : bookDockText(kind == .category ? "清除分类" : "清除标签")
    }

    private var clearMessage: String {
        switch kind {
        case .shelf: bookDockText("书籍会移出所选书架，书籍文件会保留。")
        case .category: bookDockText("受影响的书籍会变为未分类。清除一级分类会清除其整个分支。")
        case .tag: bookDockText("会从所有相关书籍中移除所选标签。")
        }
    }

    private func reload() {
        do {
            if ordersItems { groups = try model.directoryOrderGroups(kind) }
            else { rows = try model.directoryManagementRows(kind) }
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func apply(_ change: DirectoryValueChange) {
        let selection = selection
        saving = true
        Task {
            defer { saving = false }
            do {
                try await model.changeDirectoryRows(selection, change: change, scope: scope)
                selected.removeAll()
                reload()
            } catch is CancellationError {
                dismiss()
            } catch {
                reload()
                selected.formIntersection(Set(rows.map(\.id)))
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }

    private func saveOrder() {
        saving = true
        Task {
            defer { saving = false }
            do {
                try await model.saveDirectoryOrder(kind, groups: groups, scope: scope)
                dismiss()
            } catch is CancellationError {
                dismiss()
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }
}

#if DEBUG
#Preview("书架批量管理") {
    let model = AppModel.preview()
    DirectoryManagementSheet(model: model, kind: .shelf, title: "书架", ordersItems: false,
                             scope: model.directoryManagementScope)
}
#endif
