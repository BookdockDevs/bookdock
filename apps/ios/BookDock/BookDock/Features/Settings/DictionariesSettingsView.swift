import SwiftUI
import UniformTypeIdentifiers

struct DictionariesSettingsView: View {
    struct PreviewSeed {
        var signedIn: Bool = false
        var offline: Bool = false
        var canUpload: Bool = false
        var restoreAvailable: Bool = false
        var loadError: String? = nil
        var libraryItems: [DictionaryItem] = []
        var bundleItems: [DictionaryItem] = []
    }

    private enum Destination { case rules, device, instance }
    private struct Draft: Identifiable {
        let id = UUID()
        var item: DictionaryItem?
    }

    @State private var store: DictionaryStore
    @State private var destination = Destination.rules
    @State private var picker = false
    @State private var draft: Draft?
    @State private var deleting: DictionaryItem?
    @State private var exporting: DictionaryExport?
    @State private var busy = false
    @State private var error: String?
    @State private var action: Task<Void, Never>?
    @Environment(\.showBookDockToast) private var showToast
    @Environment(\.editMode) private var editMode
    private let preview: PreviewSeed?

    init(server: BookDockServer?, preview: PreviewSeed? = nil) {
        let model = DictionaryStore(server)
        if let preview {
            model.isPreview = true
            model.ready = true
            model.offline = preview.offline
            model.canUpload = preview.canUpload
            model.loadError = preview.loadError
            model.library.items = preview.libraryItems
            model.library.restoreAvailable = preview.restoreAvailable
            model.bundles.items = preview.bundleItems
            model.customOrder = []
        }
        _store = State(initialValue: model)
        self.preview = preview
    }

    private var isSignedIn: Bool {
        preview?.signedIn ?? (store.server != nil)
    }

    private var items: [DictionaryItem] {
        store.allItems
    }

    private var exportableRules: [DictionaryItem] {
        store.library.items.filter { $0.mine && !$0.mdx }
    }

    private var hasExportableAccountMdx: Bool {
        store.library.items.contains(where: { $0.mdx && $0.mine })
    }

    private var hasMoreMenuItems: Bool {
        !exportableRules.isEmpty
            || hasExportableAccountMdx
            || !store.bundles.items.isEmpty
            || (!store.offline && store.library.restoreAvailable == true)
    }

    private var deletingPresented: Binding<Bool> {
        Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } })
    }

    private var errorPresented: Binding<Bool> {
        Binding(get: { error != nil }, set: { if !$0 { error = nil } })
    }

    private var importerTypes: [UTType] {
        destination == .rules ? [.json] : [.data]
    }

    private func canDelete(_ item: DictionaryItem) -> Bool {
        item.mine || (store.owner && item.scope == "instance")
    }

    var body: some View {
        mainList
            .sheet(item: $draft) { draft in
                DictionaryRuleEditor(store: store, item: draft.item)
            }
            .sheet(item: $exporting) { export in
                DictionaryShare(export: export)
            }
            .fileImporter(
                isPresented: $picker,
                allowedContentTypes: importerTypes,
                allowsMultipleSelection: true,
                onCompletion: handleImport
            )
            .confirmationDialog(
                bookDockText("删除词典？"),
                isPresented: deletingPresented,
                titleVisibility: .visible,
                presenting: deleting
            ) { item in
                Button(bookDockText("删除"), role: .destructive) { perform { try await store.remove(item) } }
                Button(bookDockText("取消"), role: .cancel) {}
            } message: { item in
                Text(item.name)
            }
            .alert(bookDockText("词典操作失败"), isPresented: errorPresented) {
                Button(bookDockText("重试")) { perform { try await reload() } }
                Button(bookDockText("取消"), role: .cancel) {}
            } message: {
                Text(error ?? "")
            }
    }

    private var mainList: some View {
        List {
            if !store.ready && error == nil && store.loadError == nil {
                DelayedLoadingView(active: true) {
                    ProgressView()
                        .frame(maxWidth: .infinity, alignment: .center)
                }
            } else if items.isEmpty, let message = store.loadError {
                Section {
                    HStack(spacing: 10) {
                        Image(systemName: "exclamationmark.triangle")
                            .foregroundStyle(.secondary)
                        Text(message)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    Button(bookDockText("重试")) { perform { try await reload() } }
                }
            } else if items.isEmpty {
                ContentUnavailableView {
                    Label(bookDockText("暂无词典"), systemImage: "character.book.closed")
                } description: {
                    Text(bookDockText("点击右上角添加在线词典或导入本地 MDX 词典。"))
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 12)
            } else {
                Section {
                    ForEach(items) { item in
                        dictionaryRow(item, locked: !item.bundle && store.offline)
                    }
                    .onMove { offsets, target in
                        var moved = items
                        moved.move(fromOffsets: offsets, toOffset: target)
                        perform { try await store.reorderAll(moved) }
                    }
                } footer: {
                    if store.offline {
                        Text(bookDockText("离线时账号词典只读。"))
                    }
                    if let message = store.loadError {
                        Text(message)
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .disabled(busy)
        .navigationTitle(bookDockText("词典"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if busy {
                    ProgressView()
                }
                let canEditList = items.count > 1 || items.contains(where: { ($0.bundle || !store.offline) && canDelete($0) })
                if editMode?.wrappedValue.isEditing == true {
                    EditButton()
                        .disabled(busy)
                } else {
                    addMenu
                    if hasMoreMenuItems || canEditList {
                        moreMenu(canEdit: canEditList)
                    }
                }
            }
        }
        .task {
            guard preview == nil else { return }
            do { try await reload() } catch { if !Task.isCancelled { self.error = BookDockServer.userFacingMessage(for: error) } }
        }
        .refreshable {
            guard preview == nil else { return }
            do {
                try await reload()
                if !items.isEmpty {
                    if let message = store.loadError {
                        showToast(.error, message)
                    } else if store.offline {
                        showToast(.error, bookDockText("网络连接异常，请检查网络或服务器设置后重试。"))
                    }
                }
            } catch {
                if !Task.isCancelled, !items.isEmpty {
                    showToast.error(error)
                }
            }
        }
        .onDisappear { action?.cancel() }
    }

    private var addMenu: some View {
        Menu {
            if !store.offline {
                Button {
                    draft = Draft()
                } label: {
                    Label(bookDockText("新建在线词典"), systemImage: "doc.badge.plus")
                }
                Button {
                    choose(.rules)
                } label: {
                    Label(
                        isSignedIn ? bookDockText("导入规则到账号") : bookDockText("导入规则到本机"),
                        systemImage: "square.and.arrow.down"
                    )
                }
            }
            Button {
                choose(.device)
            } label: {
                Label(bookDockText("导入 MDX 到本机"), systemImage: "books.vertical")
            }
            if !store.offline && store.canUpload {
                Divider()
                Button {
                    choose(.instance)
                } label: {
                    Label(bookDockText("上传 MDX 到实例"), systemImage: "icloud.and.arrow.up")
                }
            }
        } label: {
            Image(systemName: "plus")
        }
        .disabled(busy)
        .accessibilityLabel(bookDockText("添加词典"))
    }

    private func moreMenu(canEdit: Bool) -> some View {
        Menu {
            if canEdit {
                Button {
                    editMode?.wrappedValue = .active
                } label: {
                    Label(bookDockText("编辑"), systemImage: "pencil")
                }
                if hasMoreMenuItems {
                    Divider()
                }
            }
            if !exportableRules.isEmpty {
                Button {
                    share(exportableRules)
                } label: {
                    Label(bookDockText("导出个人规则"), systemImage: "square.and.arrow.up")
                }
            }
            if hasExportableAccountMdx {
                Button {
                    share(store.library.items.filter(\.mine))
                } label: {
                    Label(bookDockText("导出全部个人词典"), systemImage: "archivebox")
                }
            }
            if !store.bundles.items.isEmpty {
                Button {
                    share(store.bundles.items)
                } label: {
                    Label(bookDockText("导出本机词典文件"), systemImage: "folder")
                }
            }
            if !store.offline && store.library.restoreAvailable == true {
                Divider()
                Button {
                    perform { try await store.restore() }
                } label: {
                    Label(bookDockText("恢复内置词典"), systemImage: "arrow.counterclockwise")
                }
            }
        } label: {
            Image(systemName: "ellipsis.circle")
        }
        .disabled(busy)
        .accessibilityLabel(bookDockText("更多操作"))
    }

    private func reload() async throws {
        if let server = store.server, !store.owner {
            async let loadTask: Void = store.load()
            async let infoTask = try? server.instanceInfo()
            try await loadTask
            let info = await infoTask
            if !store.offline {
                store.canUpload = info?.allowUserResourceUpload == true
            }
        } else {
            try await store.load()
        }
    }

    private func dictionaryRow(_ item: DictionaryItem, locked: Bool) -> some View {
        let deletable = !locked && canDelete(item)
        return HStack(spacing: 12) {
            Button {
                draft = Draft(item: item)
            } label: {
                HStack(spacing: 6) {
                    Text(item.name)
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                    if item.scope == "instance" {
                        Text(bookDockText("实例共享"))
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(Color(.tertiarySystemFill), in: Capsule())
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(locked)

            Toggle(item.name, isOn: toggleBinding(for: item))
                .labelsHidden()
                .tint(nil as Color?)
                .disabled(locked)

            if deletable && editMode?.wrappedValue.isEditing == true {
                Button(role: .destructive) {
                    deleting = item
                } label: {
                    Image(systemName: "trash")
                }
                .buttonStyle(.borderless)
                .accessibilityLabel(bookDockText("删除"))
            }
        }
        .moveDisabled(locked)
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            if deletable {
                Button(bookDockText("删除"), role: .destructive) {
                    deleting = item
                }
            }
        }
        .contextMenu {
            if !locked {
                Button {
                    draft = Draft(item: item)
                } label: {
                    Label(bookDockText("编辑词典"), systemImage: "pencil")
                }
            }
            if item.mine {
                Button {
                    share([item])
                } label: {
                    Label(bookDockText("导出"), systemImage: "square.and.arrow.up")
                }
            }
            if deletable {
                Divider()
                Button(role: .destructive) {
                    deleting = item
                } label: {
                    Label(bookDockText("删除"), systemImage: "trash")
                }
            }
        }
    }

    private func toggleBinding(for item: DictionaryItem) -> Binding<Bool> {
        Binding(
            get: { item.enabled },
            set: { _ in perform { try await store.toggle(item) } }
        )
    }

    private func handleImport(_ result: Result<[URL], Error>) {
        let rules = destination == .rules
        let upload = destination == .instance
        perform {
            try await store.importFiles(result.get(), rules: rules, upload: upload)
        }
    }

    private func choose(_ target: Destination) {
        destination = target
        picker = true
    }

    private func share(_ items: [DictionaryItem]) {
        perform { exporting = try await store.export(items) }
    }

    private func perform(_ work: @escaping () async throws -> Void) {
        guard !busy else { return }
        busy = true
        action = Task {
            defer { busy = false }
            do { try await work() }
            catch { if !Task.isCancelled { self.error = BookDockServer.userFacingMessage(for: error) } }
        }
    }
}

private struct DictionaryShare: UIViewControllerRepresentable {
    let export: DictionaryExport

    func makeUIViewController(context: Context) -> UIActivityViewController {
        let controller = UIActivityViewController(activityItems: export.urls, applicationActivities: nil)
        controller.completionWithItemsHandler = { _, _, _, _ in
            if let url = export.temporary { try? FileManager.default.removeItem(at: url) }
        }
        return controller
    }

    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}

#Preview("Dictionary settings – Device") {
    NavigationStack {
        DictionariesSettingsView(
            server: nil,
            preview: .init(
                restoreAvailable: true,
                libraryItems: [
                    .init(id: "device-1", name: "汉典", kind: "online", enabled: true, domain: "zdic.net"),
                    .init(id: "device-2", name: "Merriam-Webster", kind: "external", enabled: false, domain: "merriam-webster.com")
                ],
                bundleItems: [
                    .init(id: "device-mdx-1", name: "Oxford Advanced", kind: "mdx", enabled: true, fileNames: ["oald.mdx", "oald.mdd", "oald.css"])
                ]
            )
        )
    }
}

#Preview("Dictionary settings – Empty") {
    NavigationStack {
        DictionariesSettingsView(
            server: nil,
            preview: .init()
        )
    }
}

#Preview("Dictionary settings – Offline Snapshot") {
    NavigationStack {
        DictionariesSettingsView(
            server: nil,
            preview: .init(
                signedIn: true,
                offline: true,
                libraryItems: [
                    .init(id: "acct-1", name: "Cambridge", kind: "online", enabled: true, domain: "dictionary.cambridge.org")
                ],
                bundleItems: [
                    .init(id: "device-mdx-1", name: "牛津高阶", kind: "mdx", enabled: true, fileNames: ["oxford.mdx"])
                ]
            )
        )
    }
}
