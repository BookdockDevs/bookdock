import SwiftUI

struct BookShelfMenu: View {
    @Bindable var model: AppModel
    let book: LibraryBookItem
    let onRequestCreateShelf: () -> Void
    var onUpdated: (() -> Void)? = nil

    private var currentShelfID: String? {
        model.membership(for: book).shelfID
    }

    private var shelves: [ServerShelf] {
        model.availableShelves(for: book)
    }

    var body: some View {
        Menu {
            ForEach(shelves) { shelf in
                Button {
                    move(to: shelf)
                } label: {
                    if currentShelfID == shelf.id {
                        Label(shelf.name, systemImage: "checkmark")
                    } else {
                        Label(shelf.name, systemImage: shelf.pinned ? "pin.fill" : "tray")
                    }
                }
            }

            if currentShelfID != nil {
                Divider()
                Button(role: .destructive) {
                    removeFromShelf()
                } label: {
                    Label(bookDockText("移出书架"), systemImage: "tray.and.arrow.up")
                }
            }

            Divider()

            Button {
                onRequestCreateShelf()
            } label: {
                Label(bookDockText("新建书架…"), systemImage: "plus")
            }
        } label: {
            Label(bookDockText("移至书架"), systemImage: "tray")
        }
    }

    private func move(to shelf: ServerShelf) {
        guard currentShelfID != shelf.id else { return }
        Task {
            do {
                try await model.updateBookOrganization(for: book, shelfID: .set(shelf.id))
                onUpdated?()
            } catch {
                model.alertMessage = error.localizedDescription
            }
        }
    }

    private func removeFromShelf() {
        Task {
            do {
                try await model.updateBookOrganization(for: book, shelfID: .set(nil))
                onUpdated?()
            } catch {
                model.alertMessage = error.localizedDescription
            }
        }
    }
}

struct BookCategoryDraftPickerView: View {
    @Bindable var model: AppModel
    @Binding var categoryPath: [String]?
    var availableCategories: [ServerCategory]? = nil

    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @State private var creatingCategory = false
    @State private var createdCategory: [String]?

    private var categories: [ServerCategory] { availableCategories ?? model.directoryCategories }

    private var parsedCustomPath: [String]? {
        let parts = query
            .split(separator: "/")
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        guard !parts.isEmpty, parts.count <= 2 else { return nil }
        return Array(parts.prefix(2))
    }

    private var filteredCategories: [ServerCategory] {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !trimmed.isEmpty else { return categories }
        return categories.filter {
            $0.name.lowercased().contains(trimmed)
                || $0.path.joined(separator: " / ").lowercased().contains(trimmed)
        }
    }

    private var exactMatchExists: Bool {
        guard let custom = parsedCustomPath else { return true }
        return categories.contains { $0.path == custom }
    }

    var body: some View {
        List {
            if categoryPath != nil {
                Section {
                    Button(role: .destructive) {
                        categoryPath = nil
                        dismiss()
                    } label: {
                        Label(bookDockText("清除分类"), systemImage: "xmark.circle")
                    }
                }
            }

            if let custom = parsedCustomPath, !exactMatchExists {
                Section {
                    Button {
                        categoryPath = custom
                        dismiss()
                    } label: {
                        Label(bookDockText("设为「\(custom.joined(separator: " / "))」"), systemImage: "plus.circle")
                    }
                } footer: {
                    Text(bookDockText("支持用「/」分隔一级与二级分类，例如：文学 / 小说"))
                }
            }

            Section(bookDockText("已有分类")) {
                if filteredCategories.isEmpty {
                    Text(bookDockText("输入分类名称即可直接设置，支持「一级 / 二级」"))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                } else {
                    ForEach(filteredCategories) { category in
                        Button {
                            categoryPath = category.path
                            dismiss()
                        } label: {
                            HStack {
                                Label(category.name, systemImage: category.path.count > 1 ? "folder" : "folder.fill")
                                    .foregroundStyle(.primary)
                                    .padding(.leading, CGFloat(max(0, category.path.count - 1)) * 16)
                                Spacer()
                                if categoryPath == category.path {
                                    Image(systemName: "checkmark")
                                        .foregroundStyle(.tint)
                                        .fontWeight(.semibold)
                                }
                            }
                        }
                    }
                }
            }
            Section {
                Button {
                    creatingCategory = true
                } label: {
                    Label(bookDockText("新建分类"), systemImage: "plus")
                }
            }
        }
        .listStyle(.insetGrouped)
        .searchable(text: $query, prompt: bookDockText("搜索或输入新分类（支持 一级 / 二级）"))
        .navigationTitle(bookDockText("分类"))
        .navigationBarTitleDisplayMode(.inline)
        .sheet(isPresented: $creatingCategory, onDismiss: {
            if let createdCategory {
                categoryPath = createdCategory
                dismiss()
            }
        }) {
            DirectoryValueEditor(title: bookDockText("新建分类"), fieldLabel: bookDockText("分类名称"),
                                 parentOptions: categories.filter { $0.path.count == 1 },
                                 indicatesSave: false, name: "") { name, parent in
                createdCategory = (parent ?? []) + [name]
            }
        }
    }
}

struct BookTagDraftPickerView: View {
    @Bindable var model: AppModel
    @Binding var selectedTags: [String]
    var availableTags: [ServerTag]? = nil

    @State private var newTagInput = ""

    private var allAvailableTags: [String] {
        var result: [String] = []
        var seen = Set<String>()
        for name in selectedTags + (availableTags ?? model.directoryTags).map(\.name) {
            if seen.insert(name).inserted {
                result.append(name)
            }
        }
        return result
    }

    var body: some View {
        List {
            Section(bookDockText("添加标签")) {
                HStack(spacing: 8) {
                    TextField(bookDockText("输入标签名，可用逗号分隔多个"), text: $newTagInput)
                        .submitLabel(.done)
                        .onSubmit { addTagsFromInput() }
                    Button(bookDockText("添加")) {
                        addTagsFromInput()
                    }
                    .disabled(newTagInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }

            Section(bookDockText("全部标签")) {
                if allAvailableTags.isEmpty {
                    Text(bookDockText("暂无标签，请在上方输入添加"))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                } else {
                    ForEach(allAvailableTags, id: \.self) { tag in
                        Button {
                            toggleTag(tag)
                        } label: {
                            HStack {
                                Label(tag, systemImage: "tag")
                                    .foregroundStyle(.primary)
                                Spacer()
                                if selectedTags.contains(tag) {
                                    Image(systemName: "checkmark")
                                        .foregroundStyle(.tint)
                                        .fontWeight(.semibold)
                                }
                            }
                        }
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(bookDockText("标签"))
        .navigationBarTitleDisplayMode(.inline)
        .onDisappear {
            addTagsFromInput()
        }
    }

    private func addTagsFromInput() {
        let separators = CharacterSet(charactersIn: ",，、;；")
        let parts = newTagInput
            .components(separatedBy: separators)
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        for part in parts where !selectedTags.contains(part) {
            selectedTags.append(part)
        }
        newTagInput = ""
    }

    private func toggleTag(_ name: String) {
        if let index = selectedTags.firstIndex(of: name) {
            selectedTags.remove(at: index)
        } else {
            selectedTags.append(name)
        }
    }
}
