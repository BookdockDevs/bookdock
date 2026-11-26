import SwiftUI

struct BookMetadataEditSheet: View {
    @Bindable var model: AppModel
    let book: LibraryBookItem
    let initialAuthors: [String]
    let initialMetadata: DeviceBookMetadata
    let initialCategoryPath: [String]?
    let initialTags: [String]
    let rawBookmeta: [String: Any]
    let isCollectedShared: Bool
    let onSaved: () -> Void

    @Environment(\.dismiss) private var dismiss

    @State private var title: String
    @State private var authorsText: String
    @State private var descriptionText: String
    @State private var categoryPath: [String]?
    @State private var tags: [String]
    @State private var publisher: String
    @State private var published: String
    @State private var language: String
    @State private var isbn: String
    @State private var series: String
    @State private var seriesIndexText: String
    @State private var subjectsText: String

    @State private var saving = false
    @State private var errorMessage: String?

    init(
        model: AppModel,
        book: LibraryBookItem,
        initialAuthors: [String],
        initialMetadata: DeviceBookMetadata,
        initialCategoryPath: [String]? = nil,
        initialTags: [String] = [],
        rawBookmeta: [String: Any] = [:],
        isCollectedShared: Bool = false,
        onSaved: @escaping () -> Void
    ) {
        self.model = model
        self.book = book
        self.initialAuthors = initialAuthors
        self.initialMetadata = initialMetadata
        self.initialCategoryPath = initialCategoryPath
        self.initialTags = initialTags
        self.rawBookmeta = rawBookmeta
        self.isCollectedShared = isCollectedShared
        self.onSaved = onSaved

        _title = State(initialValue: book.title)
        _authorsText = State(initialValue: initialAuthors.joined(separator: ", "))
        _descriptionText = State(initialValue: initialMetadata.description ?? "")
        _categoryPath = State(initialValue: initialCategoryPath)
        _tags = State(initialValue: initialTags)
        _publisher = State(initialValue: initialMetadata.publisher ?? "")
        _published = State(initialValue: initialMetadata.published ?? "")
        _language = State(initialValue: initialMetadata.language ?? "")
        _isbn = State(initialValue: initialMetadata.isbn ?? "")
        _series = State(initialValue: initialMetadata.series ?? "")
        if let idx = initialMetadata.seriesIndex {
            let formatted = Int(exactly: idx).map { String($0) } ?? String(idx)
            _seriesIndexText = State(initialValue: formatted)
        } else {
            _seriesIndexText = State(initialValue: "")
        }
        _subjectsText = State(initialValue: (initialMetadata.subjects ?? []).joined(separator: ", "))
    }

    private var canSave: Bool {
        !title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !saving
    }

    var body: some View {
        NavigationStack {
            Form {
                Section(bookDockText("基础信息")) {
                    LabeledContent(bookDockText("书名")) {
                        TextField(bookDockText("必填"), text: $title)
                            .multilineTextAlignment(.trailing)
                    }

                    LabeledContent(bookDockText("作者")) {
                        TextField(bookDockText("多位作者可用逗号分隔"), text: $authorsText)
                            .multilineTextAlignment(.trailing)
                    }

                    VStack(alignment: .leading, spacing: 6) {
                        Text(bookDockText("简介"))
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                        TextEditor(text: $descriptionText)
                            .frame(minHeight: 100)
                    }
                    .padding(.vertical, 4)
                }

                Section(bookDockText("分类与标签")) {
                    NavigationLink {
                        BookCategoryDraftPickerView(model: model, categoryPath: $categoryPath)
                    } label: {
                        LabeledContent(bookDockText("分类")) {
                            Text(categoryPath?.joined(separator: " / ") ?? bookDockText("未分类"))
                                .foregroundStyle(categoryPath == nil ? .secondary : .primary)
                                .lineLimit(1)
                        }
                    }

                    NavigationLink {
                        BookTagDraftPickerView(model: model, selectedTags: $tags)
                    } label: {
                        LabeledContent(bookDockText("标签")) {
                            Text(tags.isEmpty ? bookDockText("无标签") : tags.joined(separator: " · "))
                                .foregroundStyle(tags.isEmpty ? .secondary : .primary)
                                .lineLimit(2)
                        }
                    }
                }

                if isCollectedShared {
                    Section {
                        Text(bookDockText("此书来自共享库收藏，仅可编辑卡片的书名、作者、简介与分类标签，出版信息保持只读。"))
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                } else {
                    Section(bookDockText("出版信息")) {
                        LabeledContent(bookDockText("出版社")) {
                            TextField(bookDockText("选填"), text: $publisher)
                                .multilineTextAlignment(.trailing)
                        }
                        LabeledContent(bookDockText("出版日期")) {
                            TextField(bookDockText("例如 2024-05"), text: $published)
                                .multilineTextAlignment(.trailing)
                        }
                        LabeledContent(bookDockText("语言")) {
                            TextField(bookDockText("例如 zh-CN"), text: $language)
                                .multilineTextAlignment(.trailing)
                                .textInputAutocapitalization(.never)
                        }
                        LabeledContent("ISBN") {
                            TextField(bookDockText("选填"), text: $isbn)
                                .multilineTextAlignment(.trailing)
                                .textInputAutocapitalization(.never)
                        }
                    }

                    Section(bookDockText("系列与主题")) {
                        LabeledContent(bookDockText("系列")) {
                            TextField(bookDockText("选填"), text: $series)
                                .multilineTextAlignment(.trailing)
                        }
                        LabeledContent(bookDockText("系列序号")) {
                            TextField(bookDockText("数字，选填"), text: $seriesIndexText)
                                .multilineTextAlignment(.trailing)
                                .keyboardType(.decimalPad)
                        }
                        LabeledContent(bookDockText("书籍主题")) {
                            TextField(bookDockText("多个主题可用逗号分隔"), text: $subjectsText)
                                .multilineTextAlignment(.trailing)
                        }
                    }
                }
            }
            .navigationTitle(bookDockText("编辑书籍信息"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(bookDockText("取消")) {
                        dismiss()
                    }
                    .disabled(saving)
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button(bookDockText("保存")) {
                        save()
                    }
                    .fontWeight(.semibold)
                    .disabled(!canSave)
                }
            }
            .alert("BookDock", isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
                Button(bookDockText("好"), role: .cancel) {}
            } message: {
                Text(errorMessage ?? "")
            }
        }
    }

    private func splitList(_ raw: String) -> [String] {
        let separators = CharacterSet(charactersIn: ",，、;；\n")
        return raw
            .components(separatedBy: separators)
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
    }

    private func save() {
        let trimmedTitle = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedTitle.isEmpty, !saving else { return }
        let trimmedIndex = seriesIndexText.trimmingCharacters(in: .whitespacesAndNewlines)
        let parsedIndex: Double?
        if isCollectedShared || trimmedIndex.isEmpty {
            parsedIndex = nil
        } else if let value = Double(trimmedIndex), value.isFinite, value >= 0 {
            parsedIndex = value
        } else {
            errorMessage = bookDockText("系列序号请输入有效数字。")
            return
        }

        let authors = authorsText == initialAuthors.joined(separator: ", ") ? initialAuthors : splitList(authorsText)
        let initialSubjects = initialMetadata.subjects ?? []
        let subjects = subjectsText == initialSubjects.joined(separator: ", ") ? initialSubjects : splitList(subjectsText)
        let metadata = DeviceBookMetadata(
            title: trimmedTitle,
            authors: authors.isEmpty ? nil : authors,
            description: descriptionText,
            publisher: publisher,
            published: published,
            language: language,
            isbn: isbn,
            subjects: subjects.isEmpty ? nil : subjects,
            series: series,
            seriesIndex: parsedIndex
        )
        saving = true
        Task {
            defer { saving = false }
            do {
                _ = try await model.updateBookMetadata(
                    for: book,
                    title: trimmedTitle,
                    authors: authors,
                    metadata: metadata,
                    rawBookmeta: rawBookmeta,
                    isCollectedShared: isCollectedShared,
                    descriptionChanged: descriptionText != (initialMetadata.description ?? ""),
                    categoryPath: categoryPath == initialCategoryPath ? .unchanged : .set(categoryPath),
                    tags: tags == initialTags ? .unchanged : .set(tags)
                )
                onSaved()
                model.showToast(.success, bookDockText("已保存书籍信息"))
                dismiss()
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }
}

#if DEBUG
#Preview("编辑书籍信息") {
    let meta = DeviceBookMetadata(
        title: "三体",
        authors: ["刘慈欣"],
        description: "地球文明向宇宙发出的第一声啼鸣，以太阳为中心，以光速向宇宙深处飞驰。",
        publisher: "重庆出版社",
        published: "2008-01",
        language: "zh-CN",
        isbn: "9787536692930",
        subjects: ["科幻", "长篇小说"],
        series: "地球往事",
        seriesIndex: 1
    )
    let book = LibraryBookItem.device(
        DeviceBook(id: UUID(), title: "三体", fileName: "three-body.epub", format: "epub", authors: ["刘慈欣"], fileMetadata: meta),
        readStatus: .reading
    )
    return BookMetadataEditSheet(
        model: .preview(),
        book: book,
        initialAuthors: ["刘慈欣"],
        initialMetadata: meta,
        initialCategoryPath: ["小说", "科幻"],
        initialTags: ["经典重读"]
    ) {}
}
#endif
