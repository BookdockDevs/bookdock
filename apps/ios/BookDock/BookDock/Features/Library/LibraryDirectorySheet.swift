import SwiftUI

struct LibraryDirectorySheet: View {
    @Bindable var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""

    private var trimmedQuery: String {
        query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    }

    private var filteredSharedLibraries: [ServerLibrary] {
        guard !trimmedQuery.isEmpty else { return model.sharedLibraries }
        return model.sharedLibraries.filter { $0.name.lowercased().contains(trimmedQuery) }
    }

    private var filteredShelves: [ServerShelf] {
        guard model.activeLibrary == nil else { return [] }
        guard !trimmedQuery.isEmpty else { return model.directoryShelves }
        return model.directoryShelves.filter { $0.name.lowercased().contains(trimmedQuery) }
    }

    private var filteredCategories: [ServerCategory] {
        guard !trimmedQuery.isEmpty else { return model.directoryCategories }
        return model.directoryCategories.filter {
            $0.name.lowercased().contains(trimmedQuery)
                || $0.path.joined(separator: " / ").lowercased().contains(trimmedQuery)
        }
    }

    private var filteredTags: [ServerTag] {
        guard !trimmedQuery.isEmpty else { return model.directoryTags }
        return model.directoryTags.filter { $0.name.lowercased().contains(trimmedQuery) }
    }

    var body: some View {
        NavigationStack {
            List {
                librariesSection

                if !filteredShelves.isEmpty {
                    shelvesSection
                }

                if !filteredCategories.isEmpty {
                    categoriesSection
                }

                if !filteredTags.isEmpty {
                    tagsSection
                }

                if filteredShelves.isEmpty && filteredCategories.isEmpty && filteredTags.isEmpty {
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
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        dismiss()
                    } label: {
                        Label(bookDockText("关闭"), systemImage: "xmark")
                    }
                }
            }
        }
    }

    private var librariesSection: some View {
        Section(bookDockText("书库")) {
            Button {
                model.switchLibrary(nil)
                dismiss()
            } label: {
                HStack {
                    Label(bookDockText("个人书库"), systemImage: "books.vertical")
                        .foregroundStyle(.primary)
                    Spacer()
                    if model.activeLibrary == nil && !model.viewingRecentlyDeleted {
                        Image(systemName: "checkmark")
                            .foregroundStyle(.tint)
                            .fontWeight(.semibold)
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
        Section(bookDockText("书架")) {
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
            }
        }
    }

    private var categoriesSection: some View {
        Section(bookDockText("分类")) {
            if model.selectedCategory != nil {
                Button(bookDockText("全部分类")) {
                    model.selectedCategory = nil
                    model.applyFilters()
                    dismiss()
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
        }
    }

    private var tagsSection: some View {
        Section(bookDockText("标签")) {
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
        }
    }
}

#if DEBUG
#Preview("藏书") {
    LibraryDirectorySheet(model: .preview())
}
#endif
