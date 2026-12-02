import SwiftUI

struct LibraryDirectorySheet: View {
    @Bindable var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @State private var showCreateShelfAlert = false
    @State private var newShelfName = ""
    @State private var renamingShelf: ServerShelf?
    @State private var renameShelfName = ""
    @State private var deletingShelf: ServerShelf?
    @State private var shelfError: String?

    private var trimmedQuery: String {
        query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    }

    private var showsPersonalLibrary: Bool {
        trimmedQuery.isEmpty || bookDockText("个人书库").lowercased().contains(trimmedQuery)
    }

    private var filteredSharedLibraries: [ServerLibrary] {
        guard !trimmedQuery.isEmpty else { return model.sharedLibraries }
        return model.sharedLibraries.filter { $0.name.lowercased().contains(trimmedQuery) }
    }

    private var filteredShelves: [ServerShelf] {
        guard model.isDirectoryModuleEnabled(.shelf), model.activeLibrary == nil else { return [] }
        guard !trimmedQuery.isEmpty else { return model.directoryShelves }
        return model.directoryShelves.filter { $0.name.lowercased().contains(trimmedQuery) }
    }

    private var filteredCategories: [ServerCategory] {
        guard model.isDirectoryModuleEnabled(.category) else { return [] }
        guard !trimmedQuery.isEmpty else { return model.directoryCategories }
        return model.directoryCategories.filter {
            $0.name.lowercased().contains(trimmedQuery)
                || $0.path.joined(separator: " / ").lowercased().contains(trimmedQuery)
        }
    }

    private var filteredTags: [ServerTag] {
        guard model.isDirectoryModuleEnabled(.tag) else { return [] }
        guard !trimmedQuery.isEmpty else { return model.directoryTags }
        return model.directoryTags.filter { $0.name.lowercased().contains(trimmedQuery) }
    }

    private var showsUncategorizedCategory: Bool {
        model.isDirectoryModuleEnabled(.category)
            && (trimmedQuery.isEmpty || bookDockText("未分类").lowercased().contains(trimmedQuery))
    }

    var body: some View {
        NavigationStack {
            List {
                if showsPersonalLibrary || !filteredSharedLibraries.isEmpty { librariesSection }

                if model.isDirectoryModuleEnabled(.shelf) && model.activeLibrary == nil && (!filteredShelves.isEmpty || trimmedQuery.isEmpty) {
                    shelvesSection
                }

                if model.isDirectoryModuleEnabled(.category) && (!filteredCategories.isEmpty || showsUncategorizedCategory) {
                    categoriesSection
                }

                if model.isDirectoryModuleEnabled(.tag) && !filteredTags.isEmpty {
                    tagsSection
                }

                if filteredShelves.isEmpty && filteredCategories.isEmpty && filteredTags.isEmpty && !showsUncategorizedCategory
                    && (trimmedQuery.isEmpty || (!showsPersonalLibrary && filteredSharedLibraries.isEmpty)) {
                    Section {
                        Text(trimmedQuery.isEmpty
                             ? bookDockText("暂无书架、分类或标签")
                             : bookDockText("未找到匹配的目录"))
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                }

                if trimmedQuery.isEmpty {
                    Section {
                        Button {
                            model.openRecentlyDeleted()
                            dismiss()
                        } label: {
                            HStack {
                                Label(bookDockText("最近删除"), systemImage: "trash")
                                    .foregroundStyle(.primary)
                                Spacer()
                                Text("\(model.recentlyDeletedCount)")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                if model.viewingRecentlyDeleted {
                                    Image(systemName: "checkmark")
                                        .foregroundStyle(.tint)
                                        .fontWeight(.semibold)
                                }
                            }
                        }
                    }
                }
            }
            .listStyle(.insetGrouped)
            .searchable(text: $query, prompt: bookDockText("筛选书库、书架、分类或标签"))
            .navigationTitle(bookDockText("藏书"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Menu {
                        Section(bookDockText("显示模块")) {
                            let enabledModules = model.enabledDirectoryModules
                            ForEach(DirectoryKind.allCases, id: \.self) { kind in
                                let isEnabled = model.isDirectoryModuleEnabled(kind)
                                Button {
                                    model.setDirectoryModule(kind, enabled: !isEnabled)
                                } label: {
                                    if isEnabled {
                                        Label(kindTitle(kind), systemImage: "checkmark")
                                    } else {
                                        Text(kindTitle(kind))
                                    }
                                }
                                .disabled(isEnabled && enabledModules.count <= 1)
                            }
                        }
                    } label: {
                        Label(bookDockText("显示模块"), systemImage: "ellipsis.circle")
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        dismiss()
                    } label: {
                        Label(bookDockText("关闭"), systemImage: "xmark")
                    }
                }
            }
            .alert(bookDockText("新建书架"), isPresented: $showCreateShelfAlert) {
                TextField(bookDockText("书架名称"), text: $newShelfName)
                Button(bookDockText("创建")) {
                    let name = newShelfName.trimmingCharacters(in: .whitespacesAndNewlines)
                    guard !name.isEmpty else { return }
                    Task {
                        do {
                            _ = try await model.createShelf(name: name, forceDevice: !model.isConnected)
                        } catch {
                            shelfError = error.localizedDescription
                        }
                    }
                }
                Button(bookDockText("取消"), role: .cancel) {}
            }
            .alert(
                bookDockText("重命名书架"),
                isPresented: Binding(get: { renamingShelf != nil }, set: { if !$0 { renamingShelf = nil } }),
                presenting: renamingShelf
            ) { shelf in
                TextField(bookDockText("书架名称"), text: $renameShelfName)
                Button(bookDockText("保存")) {
                    let name = renameShelfName.trimmingCharacters(in: .whitespacesAndNewlines)
                    guard !name.isEmpty else { return }
                    Task {
                        do {
                            try await model.renameShelf(shelf, to: name)
                        } catch {
                            shelfError = error.localizedDescription
                        }
                    }
                }
                Button(bookDockText("取消"), role: .cancel) {}
            }
            .alert(
                bookDockText("删除书架「\(deletingShelf?.name ?? "")」？"),
                isPresented: Binding(get: { deletingShelf != nil }, set: { if !$0 { deletingShelf = nil } }),
                presenting: deletingShelf
            ) { shelf in
                Button(bookDockText("删除书架"), role: .destructive) {
                    Task {
                        do {
                            try await model.deleteShelf(shelf)
                        } catch {
                            shelfError = error.localizedDescription
                        }
                    }
                }
                Button(bookDockText("取消"), role: .cancel) {}
            } message: { _ in
                Text(bookDockText("不会删除其中的书籍。"))
            }
            .alert(bookDockText("书坞"), isPresented: Binding(get: { shelfError != nil }, set: { if !$0 { shelfError = nil } })) {
                Button(bookDockText("好"), role: .cancel) {}
            } message: {
                Text(shelfError ?? "")
            }
        }
        .tint(.primary)
        .task {
            try? await model.refreshRecentlyDeleted()
        }
    }

    private var librariesSection: some View {
        Section(bookDockText("书库")) {
            if showsPersonalLibrary {
                Button {
                    model.switchLibrary(nil)
                    dismiss()
                } label: {
                    HStack {
                        Label(bookDockText("个人书库"), systemImage: "books.vertical")
                            .foregroundStyle(.primary)
                        Spacer()
                        Text("\(model.personalLibraryCount)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        if model.activeLibrary == nil && !model.viewingRecentlyDeleted {
                            Image(systemName: "checkmark")
                                .foregroundStyle(.tint)
                                .fontWeight(.semibold)
                        }
                    }
                }
            }

            ForEach(filteredSharedLibraries) { library in
                Button {
                    model.switchLibrary(library)
                    dismiss()
                } label: {
                    HStack {
                        Label(library.name, systemImage: "person.2")
                            .foregroundStyle(.primary)
                        Spacer()
                        if let count = library.workCount {
                            Text("\(count)")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        if model.activeLibrary?.id == library.id {
                            Image(systemName: "checkmark")
                                .foregroundStyle(.tint)
                                .fontWeight(.semibold)
                        }
                    }
                }
            }
        }
    }

    private var shelvesSection: some View {
        Section {
            if model.selectedShelf != nil {
                Button(bookDockText("全部书架")) {
                    model.selectedShelf = nil
                    model.applyFilters()
                    dismiss()
                }
            }
            ForEach(filteredShelves) { shelf in
                Button {
                    model.selectedShelf = shelf
                    model.applyFilters()
                    dismiss()
                } label: {
                    HStack {
                        Label(shelf.name, systemImage: shelf.pinned ? "pin.fill" : "tray")
                            .foregroundStyle(.primary)
                        if shelf.hidden {
                            Image(systemName: "eye.slash")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        if shelf.id.hasPrefix("device:") && model.isConnected {
                            Text(bookDockText("本机"))
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 2)
                                .background(Color(.tertiarySystemFill), in: Capsule())
                        }
                        Spacer()
                        Text("\(shelf.bookCount)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        if model.selectedShelf?.id == shelf.id {
                            Image(systemName: "checkmark")
                                .foregroundStyle(.tint)
                                .fontWeight(.semibold)
                        }
                    }
                }
                .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                    Button(role: .destructive) {
                        deletingShelf = shelf
                    } label: {
                        Label(bookDockText("删除"), systemImage: "trash")
                    }
                    Button {
                        renameShelfName = shelf.name
                        renamingShelf = shelf
                    } label: {
                        Label(bookDockText("重命名"), systemImage: "pencil")
                    }
                    .tint(.secondary)
                }
                .contextMenu {
                    Button {
                        let nextPinned = !shelf.pinned
                        Task {
                            do {
                                try await model.updateShelfVisibility(shelf, pinned: nextPinned)
                            } catch {
                                shelfError = error.localizedDescription
                            }
                        }
                    } label: {
                        Label(bookDockText(shelf.pinned ? "取消置顶" : "置顶书架"), systemImage: shelf.pinned ? "pin.slash" : "pin")
                    }
                    Button {
                        let nextHidden = !shelf.hidden
                        Task {
                            do {
                                try await model.updateShelfVisibility(shelf, hidden: nextHidden)
                            } catch {
                                shelfError = error.localizedDescription
                            }
                        }
                    } label: {
                        Label(bookDockText(shelf.hidden ? "取消隐藏" : "隐藏书架"), systemImage: shelf.hidden ? "eye" : "eye.slash")
                    }
                    Divider()
                    Button {
                        renameShelfName = shelf.name
                        renamingShelf = shelf
                    } label: {
                        Label(bookDockText("重命名"), systemImage: "pencil")
                    }
                    Button(role: .destructive) {
                        deletingShelf = shelf
                    } label: {
                        Label(bookDockText("删除书架"), systemImage: "trash")
                    }
                }
            }
            if trimmedQuery.isEmpty {
                Button {
                    newShelfName = ""
                    showCreateShelfAlert = true
                } label: {
                    Label(bookDockText("新建书架"), systemImage: "plus")
                }
            }
        } header: {
            directorySectionHeader(.shelf)
        }
    }

    private var categoriesSection: some View {
        Section {
            if model.selectedCategory != nil {
                Button(bookDockText("全部分类")) {
                    model.selectedCategory = nil
                    model.applyFilters()
                    dismiss()
                }
            }
            if trimmedQuery.isEmpty || bookDockText("未分类").lowercased().contains(trimmedQuery) {
                Button {
                    model.selectedCategory = ServerCategory(
                        id: "__uncategorized__",
                        path: [],
                        name: bookDockText("未分类"),
                        parentId: nil
                    )
                    model.applyFilters()
                    dismiss()
                } label: {
                    HStack {
                        Label(bookDockText("未分类"), systemImage: "folder.badge.questionmark")
                            .foregroundStyle(.primary)
                        Spacer()
                        Text("\(model.uncategorizedCount)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        if model.selectedCategory?.path == [] {
                            Image(systemName: "checkmark")
                                .foregroundStyle(.tint)
                                .fontWeight(.semibold)
                        }
                    }
                }
            }
            ForEach(filteredCategories) { category in
                Button {
                    model.selectedCategory = category
                    model.applyFilters()
                    dismiss()
                } label: {
                    HStack {
                        Label(category.name, systemImage: category.path.count > 1 ? "folder" : "folder.fill")
                            .foregroundStyle(.primary)
                            .padding(.leading, CGFloat(max(0, category.path.count - 1)) * 16)
                        Spacer()
                        Text("\(category.subtreeBookCount)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        if model.selectedCategory?.path == category.path {
                            Image(systemName: "checkmark")
                                .foregroundStyle(.tint)
                                .fontWeight(.semibold)
                        }
                    }
                }
            }
        } header: {
            directorySectionHeader(.category)
        }
    }

    private var tagsSection: some View {
        Section {
            if model.selectedTag != nil {
                Button(bookDockText("全部标签")) {
                    model.selectedTag = nil
                    model.applyFilters()
                    dismiss()
                }
            }
            ForEach(filteredTags) { tag in
                Button {
                    model.selectedTag = tag
                    model.applyFilters()
                    dismiss()
                } label: {
                    HStack {
                        Label(tag.name, systemImage: "tag")
                            .foregroundStyle(.primary)
                        Spacer()
                        Text("\(tag.bookCount)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        if model.selectedTag?.name == tag.name {
                            Image(systemName: "checkmark")
                                .foregroundStyle(.tint)
                                .fontWeight(.semibold)
                        }
                    }
                }
            }
        } header: {
            directorySectionHeader(.tag)
        }
    }

    private func directorySectionHeader(_ kind: DirectoryKind) -> some View {
        let current = model.directorySort(kind)
        return HStack {
            Text(kindTitle(kind))
            Spacer()
            Menu {
                ForEach(DirectorySortPreference.Mode.allCases, id: \.self) { mode in
                    let isSelected = current.mode == mode
                    Button {
                        let nextDir: DirectorySortPreference.Direction?
                        if mode == .manual {
                            nextDir = nil
                        } else if isSelected {
                            let currentDir = current.dir ?? defaultDirection(for: mode)
                            nextDir = currentDir == .asc ? .desc : .asc
                        } else {
                            nextDir = defaultDirection(for: mode)
                        }
                        model.setDirectorySort(DirectorySortPreference(mode: mode, dir: nextDir), kind: kind)
                    } label: {
                        if isSelected {
                            let dirSuffix = mode == .manual ? "" : ((current.dir ?? defaultDirection(for: mode)) == .asc ? " ↑" : " ↓")
                            Label(modeTitle(mode) + dirSuffix, systemImage: "checkmark")
                        } else {
                            Text(modeTitle(mode))
                        }
                    }
                }
            } label: {
                HStack(spacing: 3) {
                    Text(sortSummary(current))
                    Image(systemName: "arrow.up.arrow.down")
                        .font(.caption2)
                }
                .font(.caption)
                .foregroundStyle(.secondary)
                .textCase(nil)
            }
        }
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

    private func sortSummary(_ pref: DirectorySortPreference) -> String {
        if pref.mode == .manual { return modeTitle(.manual) }
        let dir = pref.dir ?? defaultDirection(for: pref.mode)
        return modeTitle(pref.mode) + (dir == .asc ? " ↑" : " ↓")
    }
}

#if DEBUG
#Preview("藏书") {
    LibraryDirectorySheet(model: .preview())
}
#endif
