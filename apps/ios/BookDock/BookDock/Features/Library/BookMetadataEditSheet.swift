import PhotosUI
import SwiftUI
import UIKit

struct BookMetadataEditSheet: View {
    @Bindable var model: AppModel
    let book: LibraryBookItem
    let initialAuthors: [String]
    let initialMetadata: DeviceBookMetadata
    let initialCategoryPath: [String]?
    let initialTags: [String]
    let rawBookmeta: [String: Any]
    let isCollectedShared: Bool
    let sharedEdit: SharedBookEditContext?
    let onSharedSaved: ((CatalogReceipt<BookDockServer.CatalogPage.Work>) -> Void)?
    let onSaved: () -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme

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
    @State private var versionName: String
    @State private var makeDefaultVersion = false

    @State private var coverChange: BookCoverChange = .unchanged
    @State private var selectedPaletteId: String?
    @State private var pickedCoverItem: PhotosPickerItem?
    @State private var previewCoverImage: UIImage?
    @State private var tempCoverURLs: [URL] = []
    @State private var showPhotoPicker = false
    @State private var showPalettePicker = false

    @State private var showLookupSheet = false
    @State private var confirmingReset = false
    @State private var resetting = false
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
        sharedEdit: SharedBookEditContext? = nil,
        onSharedSaved: ((CatalogReceipt<BookDockServer.CatalogPage.Work>) -> Void)? = nil,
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
        self.sharedEdit = sharedEdit
        self.onSharedSaved = onSharedSaved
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
        _versionName = State(initialValue: sharedEdit?.version.name ?? "")
        _selectedPaletteId = State(initialValue: book.customPaletteId)
    }

    private var canSave: Bool {
        !title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !saving && !resetting
    }

    private var hasCoverChange: Bool {
        switch coverChange {
        case .unchanged: return false
        case .set, .remove: return true
        }
    }

    private var isCoverRemoved: Bool {
        if case .remove = coverChange { return true }
        return false
    }

    private var hasExistingCoverImage: Bool {
        switch book {
        case .server(let serverBook, _):
            return serverBook.coverKey != nil
        case .device(let deviceBook, _):
            return (try? DeviceLibrary.coverData(deviceBook.id)) != nil
        }
    }

    private var hasActiveImageCover: Bool {
        previewCoverImage != nil || (!isCoverRemoved && hasExistingCoverImage)
    }

    var body: some View {
        NavigationStack {
            Form {
                if let sharedEdit, sharedEdit.work.versions.count > 1 {
                    Section(bookDockText("版本")) {
                        TextField(bookDockText("版本名称"), text: $versionName)
                        if sharedEdit.work.defaultVersionLinkId == sharedEdit.version.id {
                            Label(bookDockText("默认版本"), systemImage: "checkmark")
                        } else {
                            Toggle(bookDockText("设为默认版本"), isOn: $makeDefaultVersion)
                        }
                    }
                }
                if !isCollectedShared {
                    coverSection
                }
                basicSection
                taxonomySection
                if isCollectedShared {
                    Section {
                        Text(bookDockText("此书来自共享库收藏，仅可编辑卡片的书名、作者、简介与分类标签，出版信息保持只读。"))
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                } else {
                    publishingSection
                    seriesSection
                    actionsSection
                }
            }
            .navigationTitle(bookDockText("编辑书籍信息"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(bookDockText("取消")) {
                        dismiss()
                    }
                    .disabled(saving || resetting)
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button(bookDockText("保存")) {
                        save()
                    }
                    .fontWeight(.semibold)
                    .tint(.blue)
                    .disabled(!canSave)
                }
            }
            .photosPicker(isPresented: $showPhotoPicker, selection: $pickedCoverItem, matching: .images)
            .onChange(of: pickedCoverItem) { _, item in
                guard let item else { return }
                Task { await loadPickedCover(item) }
            }
            .sheet(isPresented: $showLookupSheet) {
                BookMetadataLookupSheet(model: model, initialQuery: title) { selection in
                    applyLookupSelection(selection)
                }
            }
            .alert(bookDockText("恢复原文件元数据？"), isPresented: $confirmingReset) {
                Button(bookDockText("恢复"), role: .destructive) {
                    Task { await resetMetadata() }
                }
                Button(bookDockText("取消"), role: .cancel) {}
            } message: {
                Text(bookDockText("将清除手动修改和刮削信息，恢复书籍原始元数据。"))
            }
            .alert(bookDockText("书坞"), isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
                Button(bookDockText("好"), role: .cancel) {}
            } message: {
                Text(errorMessage ?? "")
            }
            .onDisappear {
                cleanupTempCovers()
            }
        }
        .tint(.primary)
    }

    private var coverSection: some View {
        Section {
            VStack(spacing: 12) {
                coverPreview
                    .frame(width: 100, height: 144)
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    .shadow(color: .black.opacity(colorScheme == .dark ? 0.38 : 0.14), radius: 10, y: 5)

                Menu {
                    Button {
                        showPhotoPicker = true
                    } label: {
                        Label(bookDockText("选择照片"), systemImage: "photo")
                    }

                    if !hasActiveImageCover && sharedEdit == nil {
                        Button {
                            withAnimation(.easeInOut(duration: 0.2)) {
                                showPalettePicker.toggle()
                            }
                        } label: {
                            Label(bookDockText("封面颜色"), systemImage: "paintpalette")
                        }
                    }

                    if hasCoverChange {
                        Button {
                            coverChange = .unchanged
                            previewCoverImage = nil
                            pickedCoverItem = nil
                        } label: {
                            Label(bookDockText("还原封面"), systemImage: "arrow.uturn.backward")
                        }
                    } else if hasExistingCoverImage {
                        Button(role: .destructive) {
                            coverChange = .remove
                            previewCoverImage = nil
                            pickedCoverItem = nil
                        } label: {
                            Label(bookDockText("移除封面"), systemImage: "trash")
                        }
                    }
                } label: {
                    Text(bookDockText("编辑"))
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.primary)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 6)
                        .background(Color(.tertiarySystemFill), in: Capsule())
                }

                if showPalettePicker && !hasActiveImageCover {
                    paletteSwatchGrid
                        .padding(.horizontal, 18)
                        .padding(.vertical, 12)
                        .background(
                            Color(.secondarySystemGroupedBackground),
                            in: RoundedRectangle(cornerRadius: 14, style: .continuous)
                        )
                        .transition(.opacity.combined(with: .scale(scale: 0.96, anchor: .top)))
                }
            }
            .frame(maxWidth: .infinity)
            .listRowBackground(Color.clear)
            .listRowInsets(EdgeInsets(top: 4, leading: 0, bottom: 8, trailing: 0))
        }
    }

    private var paletteSwatchGrid: some View {
        LazyVGrid(columns: Array(repeating: GridItem(.fixed(28), spacing: 14), count: 5), spacing: 12) {
            ForEach(MorandiPalette.all) { palette in
                let activeID = selectedPaletteId ?? MorandiPalette.palette(for: book.paletteSeed, customID: nil).id
                let isSelected = activeID == palette.id
                Button {
                    selectedPaletteId = palette.id
                } label: {
                    Circle()
                        .fill(palette.background(for: colorScheme))
                        .frame(width: 26, height: 26)
                        .overlay(
                            Circle()
                                .strokeBorder(Color.primary.opacity(0.15), lineWidth: 0.75)
                        )
                        .overlay {
                            if isSelected {
                                Circle()
                                    .strokeBorder(Color.primary, lineWidth: 2)
                                    .padding(-3)
                            }
                        }
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.top, 2)
    }

    @ViewBuilder
    private var coverPreview: some View {
        if let previewCoverImage {
            Image(uiImage: previewCoverImage)
                .resizable()
                .scaledToFill()
        } else if isCoverRemoved {
            let palette = MorandiPalette.palette(for: book.paletteSeed, customID: selectedPaletteId)
            let bg = palette.background(for: colorScheme)
            let fg = palette.foreground(for: colorScheme)
            ZStack(alignment: .leading) {
                bg
                Rectangle()
                    .fill(fg.opacity(0.10))
                    .frame(width: 5)
                VStack(alignment: .leading, spacing: 6) {
                    Text(book.format.uppercased())
                        .font(.system(size: 9, weight: .semibold, design: .rounded))
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(fg.opacity(0.12), in: Capsule())
                        .foregroundStyle(fg.opacity(0.85))
                    Spacer(minLength: 4)
                    Text(title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? book.title : title)
                        .font(.system(.subheadline, design: .serif, weight: .semibold))
                        .foregroundStyle(fg)
                        .lineLimit(3)
                }
                .padding(.leading, 12)
                .padding(.trailing, 8)
                .padding(.vertical, 10)
            }
        } else {
            BookCoverView(book: book, server: model.server, paletteOverride: selectedPaletteId)
        }
    }

    private var basicSection: some View {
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
    }

    private var taxonomySection: some View {
        Section(bookDockText("分类与标签")) {
            NavigationLink {
                BookCategoryDraftPickerView(model: model, categoryPath: $categoryPath, availableCategories: sharedEdit?.categories)
            } label: {
                LabeledContent(bookDockText("分类")) {
                    Text(categoryPath?.joined(separator: " / ") ?? bookDockText("未分类"))
                        .foregroundStyle(categoryPath == nil ? .secondary : .primary)
                        .lineLimit(1)
                }
            }

            NavigationLink {
                BookTagDraftPickerView(model: model, selectedTags: $tags, availableTags: sharedEdit?.tags)
            } label: {
                LabeledContent(bookDockText("标签")) {
                    Text(tags.isEmpty ? bookDockText("无标签") : tags.joined(separator: " · "))
                        .foregroundStyle(tags.isEmpty ? .secondary : .primary)
                        .lineLimit(2)
                }
            }
        }
    }

    private var publishingSection: some View {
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
    }

    private var seriesSection: some View {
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

    private var actionsSection: some View {
        Section {
            Button {
                showLookupSheet = true
            } label: {
                Label(bookDockText("刮削书籍信息"), systemImage: "sparkles")
            }
            .disabled(saving || resetting)

            if sharedEdit == nil {
                Button(role: .destructive) {
                    confirmingReset = true
                } label: {
                    Label(bookDockText("恢复原文件元数据"), systemImage: "arrow.counterclockwise")
                }
                .disabled(saving || resetting)
            }
        }
    }

    private func loadPickedCover(_ item: PhotosPickerItem) async {
        do {
            guard let raw = try await item.loadTransferable(type: Data.self),
                  let image = UIImage(data: raw),
                  let jpeg = image.jpegData(compressionQuality: 0.9) else {
                errorMessage = bookDockText("无法读取所选图片。")
                return
            }
            let url = try writeTempCover(jpeg)
            previewCoverImage = image
            coverChange = .set(url)
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func writeTempCover(_ data: Data) throws -> URL {
        let url = FileManager.default.temporaryDirectory
            .appendingPathComponent("bookdock-cover-\(UUID().uuidString)")
            .appendingPathExtension("jpg")
        try data.write(to: url, options: .atomic)
        tempCoverURLs.append(url)
        return url
    }

    private func cleanupTempCovers() {
        for url in tempCoverURLs {
            try? FileManager.default.removeItem(at: url)
        }
        tempCoverURLs.removeAll()
    }

    private func applyLookupSelection(_ selection: MetadataLookupSelection) {
        if let value = selection.title, !value.isEmpty { title = value }
        if let value = selection.authors, !value.isEmpty { authorsText = value.joined(separator: ", ") }
        if let value = selection.description { descriptionText = value }
        if let value = selection.publisher { publisher = value }
        if let value = selection.published { published = value }
        if let value = selection.language { language = value }
        if let value = selection.isbn { isbn = value }
        if let value = selection.series { series = value }
        if let value = selection.seriesIndex { seriesIndexText = value }
        if let value = selection.subjects, !value.isEmpty {
            subjectsText = value.joined(separator: ", ")
        }
        if let newTags = selection.tags, !newTags.isEmpty {
            for tag in newTags where !tags.contains(tag) {
                tags.append(tag)
            }
        }
        if let data = selection.coverData,
           let image = UIImage(data: data),
           let jpeg = image.jpegData(compressionQuality: 0.9),
           let url = try? writeTempCover(jpeg) {
            previewCoverImage = image
            coverChange = .set(url)
        }
    }

    private func resetMetadata() async {
        resetting = true
        defer { resetting = false }
        do {
            try await model.resetBookMetadata(for: book)
            onSaved()
            dismiss()
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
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
                if let sharedEdit {
                    try await saveSharedMetadata(sharedEdit, title: trimmedTitle, authors: authors, metadata: metadata)
                    dismiss()
                    return
                }
                _ = try await model.updateBookMetadata(
                    for: book,
                    title: trimmedTitle,
                    authors: authors,
                    metadata: metadata,
                    rawBookmeta: rawBookmeta,
                    isCollectedShared: isCollectedShared,
                    descriptionChanged: descriptionText != (initialMetadata.description ?? ""),
                    categoryPath: categoryPath == initialCategoryPath ? .unchanged : .set(categoryPath),
                    tags: tags == initialTags ? .unchanged : .set(tags),
                    cover: isCollectedShared ? .unchanged : coverChange,
                    coverPaletteId: isCollectedShared || selectedPaletteId == book.customPaletteId ? .unchanged : .set(selectedPaletteId)
                )
                onSaved()
                dismiss()
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }

    private func saveSharedMetadata(_ context: SharedBookEditContext, title: String, authors: [String],
                                    metadata: DeviceBookMetadata) async throws {
        guard model.server === context.connection, context.connection.account == context.account else { throw CancellationError() }
        var work: [String: Any] = [:]
        if categoryPath != initialCategoryPath { work["categoryPath"] = categoryPath as Any? ?? NSNull() }
        if tags != initialTags { work["tags"] = tags }
        if makeDefaultVersion { work["defaultVersionLinkId"] = context.version.id }

        var version: [String: Any] = [:]
        let name = versionName.trimmingCharacters(in: .whitespacesAndNewlines)
        if name != (context.version.name ?? "") { version["name"] = name }
        if title != book.title { version["title"] = title }
        if authors != initialAuthors { version["authors"] = authors }
        let description = metadata.description ?? ""
        if description != (initialMetadata.description ?? "") { version["description"] = description }

        var rawMeta = (context.version.meta ?? [:]).mapValues(\.json)
        var changedMeta = false
        let textFields: [(String, KeyPath<DeviceBookMetadata, String?>)] = [
            ("publisher", \.publisher), ("published", \.published), ("language", \.language),
            ("isbn", \.isbn), ("series", \.series)
        ]
        for (field, keyPath) in textFields {
            let value = metadata[keyPath: keyPath]?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            if value != (initialMetadata[keyPath: keyPath] ?? "") {
                rawMeta[field] = value.isEmpty ? NSNull() : value
                changedMeta = true
            }
        }
        if metadata.seriesIndex != initialMetadata.seriesIndex {
            rawMeta["seriesIndex"] = metadata.seriesIndex as Any? ?? NSNull()
            changedMeta = true
        }
        if (metadata.subjects ?? []) != (initialMetadata.subjects ?? []) {
            rawMeta["subjects"] = metadata.subjects as Any? ?? NSNull()
            changedMeta = true
        }
        if changedMeta { version["meta"] = rawMeta }
        guard !work.isEmpty || !version.isEmpty || hasCoverChange else { return }
        let result = try await context.connection.saveSharedWork(libraryID: context.libraryID, workID: context.work.id,
            work: work, versionID: context.version.id, version: version, cover: coverChange)
        guard model.server === context.connection, context.connection.account == context.account else { throw CancellationError() }
        onSharedSaved?(result)
    }
}

struct MetadataLookupSelection {
    var title: String?
    var authors: [String]?
    var description: String?
    var publisher: String?
    var published: String?
    var language: String?
    var isbn: String?
    var series: String?
    var seriesIndex: String?
    var subjects: [String]?
    var tags: [String]?
    var coverData: Data?
}

struct BookMetadataLookupSheet: View {
    fileprivate struct ProviderOption: Identifiable, Hashable {
        let id: String
        let label: String
        let isPersonal: Bool
        let hasIcon: Bool
        let hasDetail: Bool
    }

    fileprivate struct UnifiedCandidate: Identifiable, Hashable {
        static func == (lhs: Self, rhs: Self) -> Bool { lhs.id == rhs.id }
        func hash(into hasher: inout Hasher) { hasher.combine(id) }
        let id: String
        let provider: String
        let title: String
        let authors: [String]
        let description: String?
        let publisher: String?
        let published: String?
        let isbn: String?
        let language: String?
        let coverURL: URL?
        let sourceURL: URL?
        let series: String?
        let seriesIndex: String?
        let subjects: [String]?
        let tags: [String]?
        let deviceCandidate: DeviceMetadataLookup.Candidate?

        init(server candidate: MetadataSearchCandidate) {
            self.id = "\(candidate.provider):\(candidate.id)"
            self.provider = candidate.provider
            self.title = candidate.title
            self.authors = candidate.authors
            self.description = candidate.description
            self.publisher = candidate.publisher
            self.published = candidate.published
            self.isbn = candidate.isbn
            self.language = candidate.language
            self.coverURL = candidate.coverUrl.flatMap(URL.init(string:))
            self.sourceURL = URL(string: candidate.sourceUrl)
            self.series = candidate.series
            self.seriesIndex = candidate.seriesIndex
            self.subjects = nil
            self.tags = candidate.tags
            self.deviceCandidate = nil
        }

        init(device candidate: DeviceMetadataLookup.Candidate) {
            self.id = "\(candidate.provider.rawValue):\(candidate.id)"
            self.provider = candidate.provider.rawValue
            self.title = candidate.metadata.title ?? ""
            self.authors = candidate.metadata.authors ?? []
            self.description = candidate.metadata.description
            self.publisher = candidate.metadata.publisher
            self.published = candidate.metadata.published
            self.isbn = candidate.metadata.isbn
            self.language = candidate.metadata.language
            self.coverURL = candidate.coverURL
            self.sourceURL = candidate.sourceURL
            self.series = candidate.metadata.series
            self.seriesIndex = candidate.metadata.seriesIndex.map { Int(exactly: $0).map(String.init) ?? String($0) }
            self.subjects = candidate.metadata.subjects
            self.tags = candidate.tags.isEmpty ? nil : candidate.tags
            self.deviceCandidate = candidate
        }
    }

    @Bindable var model: AppModel
    let initialQuery: String
    let onApply: (MetadataLookupSelection) -> Void

    @Environment(\.dismiss) private var dismiss

    @State private var query: String
    @State private var selectedProvider: String = "douban"
    @State private var weReadScope: String = "all"
    @State private var providers: [ProviderOption] = []
    @State private var personalIcons: [String: UIImage] = [:]
    @State private var results: [UnifiedCandidate] = []
    @State private var searched = false
    @State private var searching = false
    @State private var loadingDetail = false
    @State private var selectedDetail: UnifiedCandidate?
    @State private var errorMessage: String?

    private let isPreviewSeeded: Bool

    init(model: AppModel, initialQuery: String, onApply: @escaping (MetadataLookupSelection) -> Void) {
        self.model = model
        self.initialQuery = initialQuery
        self.onApply = onApply
        self.isPreviewSeeded = false
        _query = State(initialValue: initialQuery)
    }

    fileprivate init(
        model: AppModel,
        initialQuery: String,
        previewProviders: [ProviderOption],
        previewResults: [UnifiedCandidate],
        onApply: @escaping (MetadataLookupSelection) -> Void
    ) {
        self.model = model
        self.initialQuery = initialQuery
        self.onApply = onApply
        self.isPreviewSeeded = true
        _query = State(initialValue: initialQuery)
        _selectedProvider = State(initialValue: previewProviders.first?.id ?? "douban")
        _providers = State(initialValue: previewProviders)
        _results = State(initialValue: previewResults)
        _searched = State(initialValue: !previewResults.isEmpty)
    }

    private var usingServer: Bool {
        model.isConnected && model.server != nil
    }

    var body: some View {
        NavigationStack {
            lookupContent
            .searchable(text: $query, prompt: bookDockText("输入书名、作者或 ISBN"))
            .onSubmit(of: .search) {
                Task { await performSearch() }
            }
            .navigationTitle(bookDockText("刮削书籍信息"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) {
                        dismiss()
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("搜索")) {
                        Task { await performSearch() }
                    }
                    .disabled(query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || searching)
                }
            }
            .task {
                if !isPreviewSeeded {
                    await loadProviders()
                }
            }
            .navigationDestination(item: $selectedDetail) { candidate in
                MetadataLookupDetailView(
                    model: model,
                    candidate: candidate,
                    usingServer: usingServer
                ) { selection in
                    onApply(selection)
                    dismiss()
                }
            }
            .overlay {
                if loadingDetail {
                    ProgressView()
                        .padding(20)
                        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                }
            }
            .alert(bookDockText("书坞"), isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
                Button(bookDockText("好"), role: .cancel) {}
            } message: {
                Text(errorMessage ?? "")
            }
        }
        .tint(.primary)
    }

    private var lookupContent: some View {
        VStack(spacing: 0) {
            providerStrip
            weReadScopePicker
            Divider()
            resultsContent
        }
    }

    @ViewBuilder
    private var weReadScopePicker: some View {
        if selectedProvider == "weread" && usingServer {
            Picker(bookDockText("范围"), selection: $weReadScope) {
                Text(bookDockText("全部")).tag("all")
                Text(bookDockText("仅电子书")).tag("ebooks")
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, 16)
            .padding(.bottom, 10)
            .onChange(of: weReadScope) { _, _ in
                if !query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    Task { await performSearch() }
                }
            }
        }
    }

    private var providerStrip: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(providers) { option in
                    let isSelected = selectedProvider == option.id
                    Button {
                        selectedProvider = option.id
                        if searched && !query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                            Task { await performSearch() }
                        }
                    } label: {
                        HStack(spacing: 6) {
                            if let icon = personalIcons[option.id] {
                                Image(uiImage: icon)
                                    .resizable()
                                    .scaledToFill()
                                    .frame(width: 14, height: 14)
                                    .clipShape(RoundedRectangle(cornerRadius: 3, style: .continuous))
                            } else if !option.isPersonal {
                                Image("metadata-\(option.id)")
                                    .resizable()
                                    .scaledToFit()
                                    .frame(width: 14, height: 14)
                                    .clipShape(RoundedRectangle(cornerRadius: 3, style: .continuous))
                            }
                            Text(option.label)
                        }
                        .font(.caption.weight(.medium))
                        .padding(.horizontal, 12)
                        .padding(.vertical, 7)
                        .background(
                            isSelected ? Color.primary : Color(.tertiarySystemFill),
                            in: Capsule()
                        )
                        .foregroundStyle(isSelected ? Color(.systemBackground) : Color.primary)
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
        }
    }

    @ViewBuilder
    private var resultsContent: some View {
        if searching {
            VStack(spacing: 12) {
                ProgressView()
                Text(bookDockText("正在搜索…"))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if results.isEmpty {
            ContentUnavailableView {
                Label(
                    bookDockText(searched ? "未找到匹配结果" : "选择刮削源并搜索"),
                    systemImage: searched ? "magnifyingglass" : "sparkles"
                )
            } description: {
                Text(bookDockText(searched ? "可以尝试更换关键词或切换其他刮削源。" : "支持从内置源或已安装的个人刮削源获取书籍详情和封面。"))
            }
        } else {
            List(results) { item in
                Button {
                    Task { await openCandidate(item) }
                } label: {
                    HStack(alignment: .top, spacing: 12) {
                        LookupCandidateThumbnail(url: item.coverURL, provider: item.provider, server: usingServer ? model.server : nil)
                            .frame(width: 46, height: 64)
                            .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))

                        VStack(alignment: .leading, spacing: 4) {
                            Text(item.title)
                                .font(.body.weight(.medium))
                                .foregroundStyle(.primary)
                                .lineLimit(2)

                            if !item.authors.isEmpty {
                                Text(item.authors.joined(separator: "、"))
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }

                            let metaLine = [item.publisher, item.published].compactMap { value -> String? in
                                guard let trimmed = value?.trimmingCharacters(in: .whitespacesAndNewlines), !trimmed.isEmpty else { return nil }
                                return trimmed
                            }.joined(separator: " · ")
                            if !metaLine.isEmpty {
                                Text(metaLine)
                                    .font(.caption)
                                    .foregroundStyle(.tertiary)
                                    .lineLimit(1)
                            }
                        }

                        Spacer(minLength: 4)
                        Image(systemName: "chevron.right")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.tertiary)
                            .padding(.top, 4)
                    }
                    .padding(.vertical, 4)
                }
                .buttonStyle(.plain)
            }
            .listStyle(.plain)
        }
    }

    private func loadProviders() async {
        guard usingServer, let server = model.server else {
            providers = [
                ProviderOption(id: "openlibrary", label: "Open Library", isPersonal: false, hasIcon: false, hasDetail: true),
                ProviderOption(id: "bangumi", label: "Bangumi", isPersonal: false, hasIcon: false, hasDetail: true)
            ]
            if !providers.contains(where: { $0.id == selectedProvider }) {
                selectedProvider = "openlibrary"
            }
            return
        }

        let config = try? await server.metadataConfiguration()
        let sources = (try? await server.metadataSources()) ?? []

        var list: [ProviderOption] = [
            ProviderOption(id: "douban", label: bookDockText("豆瓣"), isPersonal: false, hasIcon: false, hasDetail: true),
            ProviderOption(id: "qidian", label: bookDockText("起点"), isPersonal: false, hasIcon: false, hasDetail: true),
            ProviderOption(id: "openlibrary", label: "Open Library", isPersonal: false, hasIcon: false, hasDetail: true),
            ProviderOption(id: "bangumi", label: "Bangumi", isPersonal: false, hasIcon: false, hasDetail: true)
        ]
        if config?.weread == true {
            list.insert(ProviderOption(id: "weread", label: bookDockText("微信读书"), isPersonal: false, hasIcon: false, hasDetail: true), at: 1)
        }
        if config?.googlebooks == true {
            list.insert(ProviderOption(id: "googlebooks", label: "Google Books", isPersonal: false, hasIcon: false, hasDetail: false), at: list.count - 2)
        }
        for source in sources {
            let pid = "personal:\(source.sourceId)"
            list.append(ProviderOption(id: pid, label: source.name, isPersonal: true, hasIcon: source.hasIcon, hasDetail: source.hasDetail))
            if source.hasIcon {
                Task {
                    if let data = try? await server.metadataSourceIcon(source.sourceId),
                       let image = UIImage(data: data) {
                        personalIcons[pid] = image
                    }
                }
            }
        }
        providers = list
        if !providers.contains(where: { $0.id == selectedProvider }) {
            selectedProvider = providers.first?.id ?? "douban"
        }
    }

    private func performSearch() async {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, !searching else { return }
        searching = true
        defer { searching = false }
        errorMessage = nil

        do {
            if usingServer, let server = model.server {
                let candidates = try await server.searchMetadata(
                    provider: selectedProvider,
                    query: trimmed,
                    weReadScope: selectedProvider == "weread" ? weReadScope : nil
                )
                results = candidates.map(UnifiedCandidate.init(server:))
            } else {
                let provider = DeviceMetadataLookup.Provider(rawValue: selectedProvider) ?? .openlibrary
                let candidates = try await DeviceMetadataLookup.shared.search(trimmed, in: provider)
                results = candidates.map(UnifiedCandidate.init(device:))
            }
            searched = true
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func openCandidate(_ item: UnifiedCandidate) async {
        let option = providers.first(where: { $0.id == item.provider })
        let needsDetail = item.deviceCandidate != nil
            || ["douban", "weread", "qidian"].contains(item.provider)
            || (option?.isPersonal == true && option?.hasDetail == true)

        guard needsDetail else {
            selectedDetail = item
            return
        }

        loadingDetail = true
        defer { loadingDetail = false }

        do {
            if let deviceCandidate = item.deviceCandidate {
                let detailed = try await DeviceMetadataLookup.shared.detail(for: deviceCandidate)
                selectedDetail = UnifiedCandidate(device: detailed)
            } else if usingServer, let server = model.server {
                let rawID = item.id.split(separator: ":", maxSplits: 1).dropFirst().first.map(String.init) ?? item.id
                let detailed = try await server.metadataDetail(provider: item.provider, id: rawID)
                selectedDetail = UnifiedCandidate(server: detailed)
            } else {
                selectedDetail = item
            }
        } catch {
            selectedDetail = item
        }
    }
}

private struct LookupCandidateThumbnail: View {
    let url: URL?
    let provider: String
    let server: BookDockServer?

    @State private var image: UIImage?

    var body: some View {
        ZStack {
            Color(.tertiarySystemFill)
            if let image {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFill()
            } else {
                Image(systemName: "book.closed")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
        .task(id: url) {
            guard let url else { return }
            if let server {
                if let data = try? await server.metadataCover(provider: provider, url: url),
                   let loaded = UIImage(data: data) {
                    image = loaded
                }
            } else if let (data, _) = try? await URLSession.shared.data(from: url),
                      let loaded = UIImage(data: data) {
                image = loaded
            }
        }
    }
}

private struct MetadataLookupDetailView: View {
    @Bindable var model: AppModel
    let candidate: BookMetadataLookupSheet.UnifiedCandidate
    let usingServer: Bool
    let onApply: (MetadataLookupSelection) -> Void

    @State private var applyCover = true
    @State private var applyTitle = true
    @State private var applyAuthors = true
    @State private var applyDescription = true
    @State private var applyPublisher = true
    @State private var applyPublished = true
    @State private var applyLanguage = true
    @State private var applyISBN = true
    @State private var applySeries = true
    @State private var applyTags = true
    @State private var applying = false
    @State private var errorMessage: String?

    var body: some View {
        Form {
            headerSection
            fieldsSection
            applySection
        }
        .navigationTitle(bookDockText("刮削结果详情"))
        .navigationBarTitleDisplayMode(.inline)
        .alert(bookDockText("书坞"), isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
            Button(bookDockText("好"), role: .cancel) {}
        } message: {
            Text(errorMessage ?? "")
        }
    }

    private var headerSection: some View {
        Section {
            HStack(alignment: .top, spacing: 14) {
                LookupCandidateThumbnail(url: candidate.coverURL, provider: candidate.provider, server: usingServer ? model.server : nil)
                    .frame(width: 68, height: 96)
                    .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))

                VStack(alignment: .leading, spacing: 4) {
                    Text(candidate.title)
                        .font(.headline)
                    if !candidate.authors.isEmpty {
                        Text(candidate.authors.joined(separator: "、"))
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    if let publisher = candidate.publisher, !publisher.isEmpty {
                        Text(publisher)
                            .font(.caption)
                            .foregroundStyle(.tertiary)
                    }
                }
            }
            .padding(.vertical, 4)

            if candidate.coverURL != nil {
                Toggle(bookDockText("应用封面"), isOn: $applyCover)
                    .tint(nil as Color?)
            }
        }
    }

    private var fieldsSection: some View {
        Section(bookDockText("选择要应用的字段")) {
            if !candidate.title.isEmpty {
                Toggle(isOn: $applyTitle) {
                    LabeledContent(bookDockText("书名"), value: candidate.title)
                }
            }
            if !candidate.authors.isEmpty {
                Toggle(isOn: $applyAuthors) {
                    LabeledContent(bookDockText("作者"), value: candidate.authors.joined(separator: "、"))
                }
            }
            if let desc = candidate.description, !desc.isEmpty {
                Toggle(isOn: $applyDescription) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(bookDockText("简介"))
                        Text(desc)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(3)
                    }
                }
            }
            if let publisher = candidate.publisher, !publisher.isEmpty {
                Toggle(isOn: $applyPublisher) {
                    LabeledContent(bookDockText("出版社"), value: publisher)
                }
            }
            if let published = candidate.published, !published.isEmpty {
                Toggle(isOn: $applyPublished) {
                    LabeledContent(bookDockText("出版日期"), value: published)
                }
            }
            if let language = candidate.language, !language.isEmpty {
                Toggle(isOn: $applyLanguage) {
                    LabeledContent(bookDockText("语言"), value: language)
                }
            }
            if let isbn = candidate.isbn, !isbn.isEmpty {
                Toggle(isOn: $applyISBN) {
                    LabeledContent("ISBN", value: isbn)
                }
            }
            if let series = candidate.series, !series.isEmpty {
                Toggle(isOn: $applySeries) {
                    LabeledContent(bookDockText("系列"), value: series)
                }
            }
            if let tags = candidate.tags, !tags.isEmpty {
                Toggle(isOn: $applyTags) {
                    LabeledContent(bookDockText("标签"), value: tags.joined(separator: " · "))
                }
            }
        }
        .tint(nil as Color?)
    }

    private var applySection: some View {
        Section {
            Button {
                Task { await applySelected() }
            } label: {
                HStack {
                    Spacer()
                    if applying {
                        ProgressView()
                    } else {
                        Text(bookDockText("应用所选字段"))
                            .fontWeight(.semibold)
                    }
                    Spacer()
                }
            }
            .disabled(applying)
        }
    }

    private func applySelected() async {
        applying = true
        defer { applying = false }

        var coverData: Data?
        if applyCover, let url = candidate.coverURL {
            do {
                if usingServer, let server = model.server {
                    coverData = try await server.metadataCover(provider: candidate.provider, url: url)
                } else if let deviceCandidate = candidate.deviceCandidate {
                    coverData = try await DeviceMetadataLookup.shared.cover(for: deviceCandidate)
                }
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
                return
            }
        }

        let selection = MetadataLookupSelection(
            title: applyTitle ? candidate.title : nil,
            authors: applyAuthors ? candidate.authors : nil,
            description: applyDescription ? candidate.description : nil,
            publisher: applyPublisher ? candidate.publisher : nil,
            published: applyPublished ? candidate.published : nil,
            language: applyLanguage ? candidate.language : nil,
            isbn: applyISBN ? candidate.isbn : nil,
            series: applySeries ? candidate.series : nil,
            seriesIndex: applySeries ? candidate.seriesIndex : nil,
            subjects: candidate.subjects,
            tags: applyTags ? candidate.tags : nil,
            coverData: coverData
        )
        onApply(selection)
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

#Preview("刮削书籍信息") {
    return BookMetadataLookupSheet(model: .preview(), initialQuery: "三体") { _ in }
}

#Preview("刮削 · 搜索结果") {
    let providers: [BookMetadataLookupSheet.ProviderOption] = [
        .init(id: "douban", label: "豆瓣", isPersonal: false, hasIcon: false, hasDetail: true),
        .init(id: "weread", label: "微信读书", isPersonal: false, hasIcon: false, hasDetail: true),
        .init(id: "qidian", label: "起点", isPersonal: false, hasIcon: false, hasDetail: true),
        .init(id: "openlibrary", label: "Open Library", isPersonal: false, hasIcon: false, hasDetail: true),
        .init(id: "bangumi", label: "Bangumi", isPersonal: false, hasIcon: false, hasDetail: true)
    ]
    let candidates: [BookMetadataLookupSheet.UnifiedCandidate] = [
        .init(server: MetadataSearchCandidate(
            id: "1", provider: "douban", title: "三体", authors: ["刘慈欣"],
            description: "地球文明向宇宙发出的第一声啼鸣。", publisher: "重庆出版社", published: "2008-01",
            isbn: "9787536692930", language: "zh-CN", coverUrl: nil, sourceUrl: "https://book.douban.com/subject/2567698/",
            series: "地球往事", seriesIndex: "1", category: "科幻", tags: ["科幻", "雨果奖"]
        )),
        .init(server: MetadataSearchCandidate(
            id: "2", provider: "douban", title: "三体Ⅱ·黑暗森林", authors: ["刘慈欣"],
            description: nil, publisher: "重庆出版社", published: "2008-05",
            isbn: "9787536693968", language: "zh-CN", coverUrl: nil, sourceUrl: "https://book.douban.com/subject/3066477/",
            series: "地球往事", seriesIndex: "2", category: "科幻", tags: ["科幻"]
        )),
        .init(server: MetadataSearchCandidate(
            id: "3", provider: "douban", title: "三体Ⅲ·死神永生", authors: ["刘慈欣"],
            description: nil, publisher: "重庆出版社", published: "2010-11",
            isbn: "9787229030933", language: "zh-CN", coverUrl: nil, sourceUrl: "https://book.douban.com/subject/5363767/",
            series: "地球往事", seriesIndex: "3", category: "科幻", tags: ["科幻"]
        ))
    ]
    return BookMetadataLookupSheet(
        model: .preview(),
        initialQuery: "三体",
        previewProviders: providers,
        previewResults: candidates
    ) { _ in }
}

#Preview("刮削 · 结果详情") {
    let candidate = BookMetadataLookupSheet.UnifiedCandidate(server: MetadataSearchCandidate(
        id: "1", provider: "douban", title: "三体", authors: ["刘慈欣"],
        description: "文化大革命如火如荼进行的同时，军方探寻外星文明的绝密计划“红岸工程”取得了突破性进展。",
        publisher: "重庆出版社", published: "2008-01", isbn: "9787536692930", language: "zh-CN",
        coverUrl: nil, sourceUrl: "https://book.douban.com/subject/2567698/",
        series: "地球往事", seriesIndex: "1", category: "科幻", tags: ["科幻", "雨果奖"]
    ))
    return NavigationStack {
        MetadataLookupDetailView(model: .preview(), candidate: candidate, usingServer: false) { _ in }
    }
    .tint(.primary)
}
#endif
