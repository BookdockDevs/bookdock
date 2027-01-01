import SwiftUI

struct LibraryDirectorySheet: View {
    private struct PersonalLibraryRename {
        let name: String
        let connection: BookDockServer?
    }

    private struct ClassificationEdit: Identifiable {
        let row: DirectoryRow
        let parents: [ServerCategory]?
        let parent: [String]?
        let scope: DirectoryManagementScope
        var id: Data { row.id }
    }

    private struct DirectoryManagement: Identifiable {
        let id = UUID()
        let kind: DirectoryKind
        let ordersItems: Bool
        let scope: DirectoryManagementScope
    }

    @Bindable var model: AppModel
    var preparingDeviceLibrary = false
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @State private var personalLibraryRename: PersonalLibraryRename?
    @State private var renamePersonalLibraryName = ""
    @State private var showCreateShelfAlert = false
    @State private var newShelfName = ""
    @State private var renamingShelf: ServerShelf?
    @State private var renameShelfName = ""
    @State private var deletingShelf: ServerShelf?
    @State private var shelfError: String?
    @State private var classificationEdit: ClassificationEdit?
    @State private var clearingClassification: DirectoryRow?
    @State private var clearingScope: DirectoryManagementScope?
    @State private var management: DirectoryManagement?
    @State private var changingClassification = false
    @State private var showDiscovery = false

    private var trimmedQuery: String {
        query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    }

    private var showsPersonalLibrary: Bool {
        trimmedQuery.isEmpty || model.personalLibraryTitle.lowercased().contains(trimmedQuery)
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

    private var needsServerDirectory: Bool {
        !model.viewingRecentlyDeleted && !model.hasServerDirectory
            && (model.isRestoringSession || model.usesServerDirectory
                || (model.server != nil && model.activeLibrary == nil && model.isDirectoryModuleEnabled(.shelf)))
    }

    private var directoryError: String? {
        guard needsServerDirectory else { return nil }
        return model.directoryLoadError
            ?? (model.activeLibrary == nil ? model.shelvesLoadError : nil)
            ?? model.catalogLoadError
    }

    private var deviceDirectoryLoading: Bool {
        preparingDeviceLibrary && model.usesDeviceDirectory
    }

    private var directoryLoading: Bool {
        let loadingServer = needsServerDirectory && (directoryError == nil || model.refreshing || model.catalogHomeRequest != nil)
        return deviceDirectoryLoading || loadingServer
    }

    var body: some View {
        NavigationStack {
            List {
                if showsPersonalLibrary || !filteredSharedLibraries.isEmpty { librariesSection }

                if !deviceDirectoryLoading {
                    if model.isDirectoryModuleEnabled(.shelf) && model.activeLibrary == nil && (!filteredShelves.isEmpty || trimmedQuery.isEmpty) {
                        shelvesSection
                    }

                    if model.isDirectoryModuleEnabled(.category) && (!filteredCategories.isEmpty || showsUncategorizedCategory) {
                        categoriesSection
                    }

                    if model.isDirectoryModuleEnabled(.tag) && (!filteredTags.isEmpty || (trimmedQuery.isEmpty && model.hasManageableDirectoryTags)) {
                        tagsSection
                    }
                }

                if directoryLoading {
                    Section {
                        VStack(alignment: .leading, spacing: 26) {
                            ForEach(0..<3, id: \.self) { index in
                                HStack(spacing: 12) {
                                    SkeletonBlock(width: 18, height: 18, cornerRadius: 9)
                                    SkeletonBlock(width: index == 1 ? 144 : 96, height: 14, cornerRadius: 4)
                                }
                            }
                        }
                        .accessibilityElement(children: .ignore)
                        .accessibilityLabel(bookDockText("正在加载"))
                    }
                } else if let directoryError {
                    Section {
                        Text(directoryError)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                        Button(bookDockText("重试")) {
                            Task { await reloadDirectory() }
                        }
                    }
                } else if filteredShelves.isEmpty && filteredCategories.isEmpty && filteredTags.isEmpty && !showsUncategorizedCategory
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
            .searchable(text: $query, prompt: bookDockText("搜索目录"))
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
            .sheet(item: $management) { request in
                DirectoryManagementSheet(model: model, kind: request.kind, title: kindTitle(request.kind),
                                         ordersItems: request.ordersItems, scope: request.scope)
            }
            .sheet(isPresented: $showDiscovery) {
                LibraryDiscoverySheet(model: model) { library in
                    model.switchLibrary(library)
                    dismiss()
                }
            }
            .sheet(item: $classificationEdit) { edit in
                let category = edit.row.kind == .category
                DirectoryValueEditor(title: bookDockText(category ? "编辑分类" : "重命名标签"),
                                     fieldLabel: bookDockText(category ? "分类名称" : "标签名称"),
                                     parentOptions: edit.parents, name: edit.row.name, parent: edit.parent) { name, parent in
                    let parentChange: AppModel.FieldUpdate<[String]?> = edit.parents != nil && parent != edit.parent ? .set(parent) : .unchanged
                    if name != edit.row.name || parent != edit.parent {
                        try await model.changeDirectoryRows([edit.row], change: .edit(name: name, parentPath: parentChange), scope: edit.scope)
                    }
                }
            }
            .alert(bookDockText("清除「\(clearingClassification?.title ?? "")」？"),
                   isPresented: Binding(get: { clearingClassification != nil }, set: { if !$0 { clearingClassification = nil } }),
                   presenting: clearingClassification) { row in
                Button(bookDockText("清除"), role: .destructive) {
                    if let clearingScope { changeClassification(row, .clear, scope: clearingScope) }
                }
                Button(bookDockText("取消"), role: .cancel) {}
            } message: { row in
                Text(bookDockText(row.kind == .category
                                  ? "受影响的书籍会变为未分类。清除一级分类会清除其整个分支。"
                                  : "会从所有相关书籍中移除该标签。"))
            }
            .alert(bookDockText("新建书架"), isPresented: $showCreateShelfAlert) {
                TextField(bookDockText("书架名称"), text: $newShelfName)
                Button(bookDockText("创建")) {
                    let name = newShelfName.trimmingCharacters(in: .whitespacesAndNewlines)
                    guard !name.isEmpty else { return }
                    Task {
                        do {
                            _ = try await model.createShelf(name: name, forceDevice: model.createShelfOnDevice)
                        } catch {
                            shelfError = BookDockServer.userFacingMessage(for: error)
                        }
                    }
                }
                Button(bookDockText("取消"), role: .cancel) {}
            }
            .alert(
                bookDockText("重命名个人书库"),
                isPresented: Binding(get: { personalLibraryRename != nil }, set: { if !$0 { personalLibraryRename = nil } }),
                presenting: personalLibraryRename
            ) { rename in
                TextField(bookDockText("书库名称"), text: $renamePersonalLibraryName)
                Button(bookDockText("保存")) {
                    let name = renamePersonalLibraryName.trimmingCharacters(in: .whitespacesAndNewlines)
                    guard !name.isEmpty, name != rename.name else { return }
                    if name.utf16.count > 64 {
                        shelfError = bookDockText("书库名称最多 64 个字符。")
                        return
                    }
                    Task {
                        do {
                            try await model.renamePersonalLibrary(to: name, using: rename.connection)
                        } catch is CancellationError {
                            return
                        } catch {
                            shelfError = BookDockServer.userFacingMessage(for: error)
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
                            shelfError = BookDockServer.userFacingMessage(for: error)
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
                            shelfError = BookDockServer.userFacingMessage(for: error)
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
            guard needsServerDirectory, directoryError == nil, !model.isRestoringSession,
                  !model.refreshing, model.catalogHomeRequest == nil else { return }
            await reloadDirectory()
        }
        .task {
            try? await model.refreshRecentlyDeleted()
        }
    }

    private func reloadDirectory() async {
        if model.activeLibrary == nil && model.privateLibrary == nil {
            try? await model.refreshAll()
        } else {
            try? await model.reloadActiveContext(refreshShelves: model.activeLibrary == nil)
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
                        Label(model.personalLibraryTitle, systemImage: "books.vertical")
                            .foregroundStyle(.primary)
                        Spacer()
                        if !deviceDirectoryLoading {
                            Text("\(model.personalLibraryCount)")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        if model.activeLibrary == nil && !model.viewingRecentlyDeleted {
                            Image(systemName: "checkmark")
                                .foregroundStyle(.tint)
                                .fontWeight(.semibold)
                        }
                    }
                }
                .contextMenu {
                    if model.canRenamePersonalLibrary {
                        Button {
                            renamePersonalLibraryName = model.personalLibraryTitle
                            personalLibraryRename = PersonalLibraryRename(name: model.personalLibraryTitle, connection: model.server)
                        } label: {
                            Label(bookDockText("重命名"), systemImage: "pencil")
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
            if model.server?.account != nil && trimmedQuery.isEmpty {
                Button {
                    showDiscovery = true
                } label: {
                    Label(bookDockText("探索共享书库"), systemImage: "safari")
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
                .contextMenu {
                    Button {
                        let nextPinned = !shelf.pinned
                        Task {
                            do {
                                try await model.updateShelfVisibility(shelf, pinned: nextPinned)
                            } catch {
                                shelfError = BookDockServer.userFacingMessage(for: error)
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
                                shelfError = BookDockServer.userFacingMessage(for: error)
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
                        if category.pinned {
                            Image(systemName: "pin.fill")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .accessibilityLabel(bookDockText("置顶"))
                        }
                        if category.hidden {
                            Image(systemName: "eye.slash")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .accessibilityLabel(bookDockText("隐藏"))
                        }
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
                .contextMenu { classificationMenu(.category(category)) }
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
                        if tag.pinned {
                            Image(systemName: "pin.fill")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .accessibilityLabel(bookDockText("置顶"))
                        }
                        if tag.hidden {
                            Image(systemName: "eye.slash")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .accessibilityLabel(bookDockText("隐藏"))
                        }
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
                .contextMenu { classificationMenu(.tag(tag)) }
            }
        } header: {
            directorySectionHeader(.tag)
        }
    }

    @ViewBuilder
    private func classificationMenu(_ row: DirectoryRow) -> some View {
        if model.canManageClassification && !changingClassification {
            Button {
                changeClassification(row, .pin(!row.pinned), scope: model.directoryManagementScope)
            } label: {
                Label(bookDockText(row.pinned ? "取消置顶" : "置顶"), systemImage: row.pinned ? "pin.slash" : "pin")
            }
            Button {
                changeClassification(row, .hide(!row.hidden), scope: model.directoryManagementScope)
            } label: {
                Label(bookDockText(row.hidden ? "取消隐藏" : "隐藏"), systemImage: row.hidden ? "eye" : "eye.slash")
            }
            Divider()
            Button {
                editClassification(row)
            } label: {
                Label(bookDockText(row.kind == .category ? "编辑分类" : "重命名"), systemImage: "pencil")
            }
            Button(role: .destructive) {
                clearingScope = model.directoryManagementScope
                clearingClassification = row
            } label: {
                Label(bookDockText(row.kind == .category ? "清除分类" : "清除标签"), systemImage: "trash")
            }
        }
    }

    private func editClassification(_ row: DirectoryRow) {
        var parents: [ServerCategory]?
        var parent: [String]?
        if case .category(let category) = row {
            do {
                let categories = try model.directoryManagementRows(.category)
                if category.parentId != nil || !categories.contains(where: { $0.parent == category.id }) {
                    parents = categories.compactMap { candidate in
                        guard case .category(let root) = candidate, root.parentId == nil, candidate.id != row.id else { return nil }
                        return root
                    }
                    parent = category.path.count == 2 ? Array(category.path.prefix(1)) : nil
                }
            } catch {
                shelfError = BookDockServer.userFacingMessage(for: error)
                return
            }
        }
        classificationEdit = ClassificationEdit(row: row, parents: parents, parent: parent, scope: model.directoryManagementScope)
    }

    private func changeClassification(_ row: DirectoryRow, _ change: DirectoryValueChange, scope: DirectoryManagementScope) {
        changingClassification = true
        Task {
            defer { changingClassification = false }
            do { try await model.changeDirectoryRows([row], change: change, scope: scope) }
            catch is CancellationError {}
            catch { shelfError = BookDockServer.userFacingMessage(for: error) }
        }
    }

    private func directorySectionHeader(_ kind: DirectoryKind) -> some View {
        let current = model.directorySort(kind)
        let direction = current.dir ?? defaultDirection(for: current.mode)
        return HStack {
            Text(kindTitle(kind))
            Spacer()
            Menu {
                Section(bookDockText("排序方式")) {
                    ForEach(DirectorySortPreference.Mode.allCases, id: \.self) { mode in
                        Button {
                            guard mode != current.mode else { return }
                            let nextDirection = mode == .manual ? nil : defaultDirection(for: mode)
                            model.setDirectorySort(DirectorySortPreference(mode: mode, dir: nextDirection), kind: kind)
                        } label: {
                            if current.mode == mode {
                                Label(modeTitle(mode), systemImage: "checkmark")
                            } else {
                                Text(modeTitle(mode))
                            }
                        }
                    }
                }
                if current.mode != .manual {
                    Section {
                        ForEach(DirectorySortPreference.Direction.allCases, id: \.self) { choice in
                            Button {
                                model.setDirectorySort(DirectorySortPreference(mode: current.mode, dir: choice), kind: kind)
                            } label: {
                                if direction == choice {
                                    Label(directionTitle(choice), systemImage: "checkmark")
                                } else {
                                    Text(directionTitle(choice))
                                }
                            }
                        }
                    }
                }
                if kind == .shelf || model.canManageClassification {
                    Section {
                        Button {
                            management = DirectoryManagement(kind: kind, ordersItems: true, scope: model.directoryManagementScope)
                        } label: {
                            Label(bookDockText("手动排序"), systemImage: "line.3.horizontal")
                        }
                        Button {
                            management = DirectoryManagement(kind: kind, ordersItems: false, scope: model.directoryManagementScope)
                        } label: {
                            Label(bookDockText("批量管理"), systemImage: "checkmark.circle")
                        }
                    }
                }
            } label: {
                HStack(spacing: 3) {
                    Text(modeTitle(current.mode))
                    Image(systemName: current.mode == .manual ? "chevron.down" : (direction == .asc ? "arrow.up" : "arrow.down"))
                        .font(.caption2)
                }
                .font(.caption)
                .foregroundStyle(.secondary)
                .textCase(nil)
            }
            .accessibilityLabel(bookDockText("排序方式"))
            .accessibilityValue(current.mode == .manual ? modeTitle(.manual) : "\(modeTitle(current.mode)), \(directionTitle(direction))")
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

    private func directionTitle(_ direction: DirectorySortPreference.Direction) -> String {
        direction == .asc ? bookDockText("升序") : bookDockText("降序")
    }
}

#if DEBUG
#Preview("藏书") {
    LibraryDirectorySheet(model: .preview())
}

#Preview("藏书 - 首次读取目录") {
    let model = AppModel.preview(empty: true)
    model.isRestoringSession = true
    return LibraryDirectorySheet(model: model)
}
#endif
