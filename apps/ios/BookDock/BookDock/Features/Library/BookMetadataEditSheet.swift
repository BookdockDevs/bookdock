import PhotosUI
import SwiftUI
import UIKit

private let metadataDescriptionMaxLength = 4000

struct MetadataLookupDraft {
    var title: String
    var authors: [String]
    var description: String
    var categoryPath: [String]?
    var tags: [String]
    var publisher: String
    var published: String
    var language: String
    var isbn: String
    var series: String
    var seriesIndex: String
    var subjects: [String]
    var hasCover: Bool
}

struct MetadataLookupProviderOption: Identifiable, Hashable {
    let id: String
    let label: String
    let isPersonal: Bool
    let hasIcon: Bool
    let hasDetail: Bool
    var isDevicePersonal = false
}

@MainActor
private func resolveMetadataLookupProviders(
    usingServer: Bool,
    server: BookDockServer?,
    config: MetadataLookupConfiguration?,
    sources: [PersonalMetadataSource]
) -> [MetadataLookupProviderOption] {
    let local = DeviceMetadataCredentials.configuration()
    let resolved = MetadataLookupConfiguration(
        googlebooks: local.googlebooks || (usingServer && config?.googlebooks == true),
        weread: local.weread || (usingServer && config?.weread == true),
        keys: nil
    )
    let deviceSources = DevicePersonalMetadataPackage.list().filter {
        MetadataSourceOwner.usesDeviceSource($0.id, account: server?.account, accountSources: sources)
    }
    let deviceIDs = Set(deviceSources.map(\.id))
    return builtInMetadataProviderOptions(
        config: resolved, sources: deviceSources + sources.filter { !deviceIDs.contains($0.id) }, deviceIDs: deviceIDs
    )
}

@MainActor
private func builtInMetadataProviderOptions(
    config: MetadataLookupConfiguration?,
    sources: [PersonalMetadataSource],
    deviceIDs: Set<String> = []
) -> [MetadataLookupProviderOption] {
    var list: [MetadataLookupProviderOption] = [
        MetadataLookupProviderOption(id: "douban", label: bookDockText("豆瓣"), isPersonal: false, hasIcon: false, hasDetail: true),
        MetadataLookupProviderOption(id: "qidian", label: bookDockText("起点"), isPersonal: false, hasIcon: false, hasDetail: true),
        MetadataLookupProviderOption(id: "openlibrary", label: "Open Library", isPersonal: false, hasIcon: false, hasDetail: true),
        MetadataLookupProviderOption(id: "bangumi", label: "Bangumi", isPersonal: false, hasIcon: false, hasDetail: true)
    ]
    if config?.weread == true {
        list.insert(MetadataLookupProviderOption(id: "weread", label: bookDockText("微信读书"), isPersonal: false, hasIcon: false, hasDetail: true), at: 1)
    }
    if config?.googlebooks == true {
        list.insert(MetadataLookupProviderOption(id: "googlebooks", label: "Google Books", isPersonal: false, hasIcon: false, hasDetail: false), at: list.count - 2)
    }
    for source in sources {
        let pid = "personal:\(source.sourceId)"
        list.append(MetadataLookupProviderOption(id: pid, label: source.name, isPersonal: true, hasIcon: source.hasIcon,
                                                 hasDetail: source.hasDetail, isDevicePersonal: deviceIDs.contains(source.id)))
    }
    return list
}

private struct LookupSheetLaunch: Identifiable {
    let id = UUID()
    let provider: String
}

struct BookMetadataEditSheet: View {
    @Bindable var model: AppModel
    let book: LibraryBookItem
    let initialAuthors: [String]
    let initialMetadata: DeviceBookMetadata
    let initialCategoryPath: [String]?
    let initialTags: [String]
    let rawBookmeta: [String: Any]
    let isCollectedShared: Bool
    let descriptionOverridden: Bool
    let sharedEdit: SharedBookEditContext?
    let onSharedSaved: ((CatalogReceipt<BookDockServer.CatalogPage.Work>) -> Void)?
    let onSaved: (CatalogUndo?) -> Void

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

    @State private var metadataSource: BookMetadataSource?
    @State private var lookupProviders: [MetadataLookupProviderOption] = []
    @State private var lookupPersonalIcons: [String: UIImage] = [:]
    @State private var lookupLaunch: LookupSheetLaunch?
    @State private var saving = false
    @State private var noticeMessage: String?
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
        descriptionOverridden: Bool = false,
        sharedEdit: SharedBookEditContext? = nil,
        onSharedSaved: ((CatalogReceipt<BookDockServer.CatalogPage.Work>) -> Void)? = nil,
        onSaved: @escaping (CatalogUndo?) -> Void
    ) {
        self.model = model
        self.book = book
        self.initialAuthors = initialAuthors
        self.initialMetadata = initialMetadata
        self.initialCategoryPath = initialCategoryPath
        self.initialTags = initialTags
        self.rawBookmeta = rawBookmeta
        self.isCollectedShared = isCollectedShared
        self.descriptionOverridden = descriptionOverridden
        self.sharedEdit = sharedEdit
        self.onSharedSaved = onSharedSaved
        self.onSaved = onSaved

        _title = State(initialValue: book.title)
        _authorsText = State(initialValue: initialAuthors.joined(separator: "、"))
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

    private var usingServer: Bool {
        model.isConnected && model.server != nil
    }

    private var effectiveLookupProviders: [MetadataLookupProviderOption] {
        if !lookupProviders.isEmpty { return lookupProviders }
        return resolveMetadataLookupProviders(
            usingServer: usingServer,
            server: model.server,
            config: model.server?.cachedMetadataConfigurationValue,
            sources: model.server?.cachedMetadataSourcesValue ?? []
        )
    }

    private var isTitleEmpty: Bool {
        title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    private var isDescriptionOversized: Bool {
        descriptionText.count > metadataDescriptionMaxLength
    }

    private var canSave: Bool {
        !isTitleEmpty && !isDescriptionOversized && !saving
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

    private var allowedSourceFields: [BookMetadataSourceField] {
        isCollectedShared ? BookMetadataSourceField.collectedShared : BookMetadataSourceField.privateAll
    }

    private var canRestoreAll: Bool {
        metadataSource?.hasAnyRestorableField(in: allowedSourceFields, currentValue: draftValue(for:)) ?? false
    }

    private var currentLookupDraft: MetadataLookupDraft {
        MetadataLookupDraft(
            title: title,
            authors: splitList(authorsText),
            description: descriptionText,
            categoryPath: categoryPath,
            tags: tags,
            publisher: publisher,
            published: published,
            language: language,
            isbn: isbn,
            series: series,
            seriesIndex: seriesIndexText,
            subjects: splitList(subjectsText),
            hasCover: hasActiveImageCover
        )
    }

    var body: some View {
        NavigationStack {
            Form {
                if let noticeMessage {
                    Section {
                        HStack(spacing: 8) {
                            Image(systemName: "info.circle")
                                .foregroundStyle(.secondary)
                            Text(noticeMessage)
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                            Spacer()
                            Button {
                                self.noticeMessage = nil
                            } label: {
                                Image(systemName: "xmark")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.tertiary)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                if let sharedEdit, sharedEdit.work.versions.count > 1 {
                    Section(bookDockText("版本")) {
                        TextField(bookDockText("版本名称"), text: $versionName)
                        if sharedEdit.work.defaultVersionLinkId == sharedEdit.version.id {
                            Label(bookDockText("默认版本"), systemImage: "checkmark")
                        } else {
                            Toggle(bookDockText("设为默认版本"), isOn: $makeDefaultVersion)
                                .tint(nil as Color?)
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
                }
                if canRestoreAll {
                    restoreSection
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
                ToolbarItemGroup(placement: .topBarTrailing) {
                    // Only show toolbar scrape menu when cover section is hidden (collected shared books)
                    // so normal books never display two duplicate scrape entries on the same screen.
                    if isCollectedShared {
                        scrapeProviderMenu {
                            Image(systemName: "sparkles")
                        }
                        .accessibilityLabel(bookDockText("在线刮削"))
                        .disabled(saving)
                    }

                    Button(bookDockText("保存")) {
                        save()
                    }
                    .fontWeight(.semibold)
                    .tint(.blue)
                    .disabled(!canSave)
                }
            }
            .task {
                async let sourceTask: Void = loadMetadataSource()
                async let providersTask: Void = preloadLookupProviders()
                _ = await (sourceTask, providersTask)
            }
            .photosPicker(isPresented: $showPhotoPicker, selection: $pickedCoverItem, matching: .images)
            .onChange(of: pickedCoverItem) { _, item in
                guard let item else { return }
                Task { await loadPickedCover(item) }
            }
            .sheet(item: $lookupLaunch) { launch in
                BookMetadataLookupSheet(
                    model: model,
                    initialQuery: title,
                    initialProvider: launch.provider,
                    currentDraft: currentLookupDraft,
                    limited: isCollectedShared
                ) { selection in
                    applyLookupSelection(selection)
                }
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

    private func scrapeProviderMenu<LabelContent: View>(@ViewBuilder label: () -> LabelContent) -> some View {
        Menu {
            ForEach(effectiveLookupProviders) { option in
                Button {
                    MetadataLookupPrefs.lastProvider = option.id
                    lookupLaunch = LookupSheetLaunch(provider: option.id)
                } label: {
                    if let icon = Self.menuIconImage(for: option, personalIcons: lookupPersonalIcons, server: model.server) {
                        Label {
                            Text(option.label)
                        } icon: {
                            Image(uiImage: icon)
                        }
                    } else {
                        Label(option.label, systemImage: "globe")
                    }
                }
            }

        } label: {
            label()
        }
        .id(lookupPersonalIcons.count)
    }

    private static func menuIconImage(
        for option: MetadataLookupProviderOption,
        personalIcons: [String: UIImage],
        server: BookDockServer?
    ) -> UIImage? {
        let source: UIImage?
        if option.isPersonal {
            if option.isDevicePersonal {
                let id = String(option.id.dropFirst("personal:".count))
                source = (try? DevicePersonalMetadataPackage.load(id))?.icon.flatMap(UIImage.init(data:))
            } else if let loaded = personalIcons[option.id] {
                source = loaded
            } else if option.id.hasPrefix("personal:"),
                      let data = server?.cachedMetadataSourceIconValue(String(option.id.dropFirst("personal:".count))) {
                source = UIImage(data: data)
            } else {
                source = nil
            }
        } else {
            source = UIImage(named: "metadata-\(option.id)")
        }
        guard let source else { return nil }
        let size = CGSize(width: 18, height: 18)
        let renderer = UIGraphicsImageRenderer(size: size)
        let rendered = renderer.image { _ in
            UIBezierPath(roundedRect: CGRect(origin: .zero, size: size), cornerRadius: 4).addClip()
            source.draw(in: CGRect(origin: .zero, size: size))
        }
        return rendered.withRenderingMode(.alwaysOriginal)
    }

    private var coverSection: some View {
        Section {
            VStack(spacing: 12) {
                coverPreview
                    .frame(width: 100, height: 144)
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    .shadow(color: .black.opacity(colorScheme == .dark ? 0.38 : 0.14), radius: 10, y: 5)

                HStack(spacing: 10) {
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
                        HStack(spacing: 5) {
                            Image(systemName: "photo")
                                .font(.caption.weight(.medium))
                            Text(bookDockText("编辑封面"))
                        }
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.primary)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 7)
                        .background(Color(.tertiarySystemFill), in: Capsule())
                    }

                    scrapeProviderMenu {
                        HStack(spacing: 5) {
                            Image(systemName: "sparkles")
                                .font(.caption.weight(.medium))
                            Text(bookDockText("在线刮削"))
                            Image(systemName: "chevron.down")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(.secondary)
                        }
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.primary)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 7)
                        .background(Color(.tertiarySystemFill), in: Capsule())
                    }
                    .disabled(saving)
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
                    Text(isTitleEmpty ? book.title : title)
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
            VStack(alignment: .leading, spacing: 4) {
                LabeledContent(bookDockText("书名")) {
                    HStack(spacing: 6) {
                        TextField(bookDockText("必填"), text: $title)
                            .multilineTextAlignment(.trailing)
                        fieldRestoreButton(for: .title)
                    }
                }
                if isTitleEmpty {
                    Text(bookDockText("请填写书名"))
                        .font(.caption)
                        .foregroundStyle(.red)
                }
            }

            LabeledContent(bookDockText("作者")) {
                HStack(spacing: 6) {
                    TextField(bookDockText("多位作者可用顿号或逗号分隔"), text: $authorsText)
                        .multilineTextAlignment(.trailing)
                    fieldRestoreButton(for: .authors)
                }
            }

            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 8) {
                    Text(bookDockText("简介"))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    if isCollectedShared && descriptionOverridden && !descriptionText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        Button(bookDockText("恢复共享库简介")) {
                            descriptionText = ""
                        }
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.orange)
                        .buttonStyle(.plain)
                        .disabled(saving)
                    }
                    Spacer()
                    fieldRestoreButton(for: .description)
                }
                TextField(bookDockText("填写书籍简介（选填）"), text: $descriptionText, axis: .vertical)
                    .lineLimit(4...10)
                    .font(.body)
                    .frame(maxWidth: .infinity, alignment: .leading)
                if isDescriptionOversized {
                    Text(bookDockText("简介不能超过 \(metadataDescriptionMaxLength) 字（当前 \(descriptionText.count) 字）"))
                        .font(.caption)
                        .foregroundStyle(.red)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.vertical, 2)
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
                HStack(spacing: 6) {
                    TextField(bookDockText("选填"), text: $publisher)
                        .multilineTextAlignment(.trailing)
                    fieldRestoreButton(for: .publisher)
                }
            }
            LabeledContent(bookDockText("出版日期")) {
                HStack(spacing: 6) {
                    TextField(bookDockText("例如 2024-05"), text: $published)
                        .multilineTextAlignment(.trailing)
                    fieldRestoreButton(for: .published)
                }
            }
            LabeledContent(bookDockText("语言")) {
                HStack(spacing: 6) {
                    TextField(bookDockText("例如 zh-CN"), text: $language)
                        .multilineTextAlignment(.trailing)
                        .textInputAutocapitalization(.never)
                    fieldRestoreButton(for: .language)
                }
            }
            LabeledContent("ISBN") {
                HStack(spacing: 6) {
                    TextField(bookDockText("选填"), text: $isbn)
                        .multilineTextAlignment(.trailing)
                        .textInputAutocapitalization(.never)
                    fieldRestoreButton(for: .isbn)
                }
            }
        }
    }

    private var seriesSection: some View {
        Section(bookDockText("系列与主题")) {
            LabeledContent(bookDockText("系列")) {
                HStack(spacing: 6) {
                    TextField(bookDockText("选填"), text: $series)
                        .multilineTextAlignment(.trailing)
                    fieldRestoreButton(for: .series)
                }
            }
            LabeledContent(bookDockText("系列序号")) {
                HStack(spacing: 6) {
                    TextField(bookDockText("数字，选填"), text: $seriesIndexText)
                        .multilineTextAlignment(.trailing)
                        .keyboardType(.decimalPad)
                    fieldRestoreButton(for: .seriesIndex)
                }
            }
            LabeledContent(bookDockText("书籍主题")) {
                HStack(spacing: 6) {
                    TextField(bookDockText("多个主题可用逗号分隔"), text: $subjectsText)
                        .multilineTextAlignment(.trailing)
                    fieldRestoreButton(for: .subjects)
                }
            }
        }
    }

    private var restoreSection: some View {
        Section {
            Button {
                restoreAllFromSource()
            } label: {
                Label(
                    bookDockText(metadataSource?.isShared == true ? "恢复为共享库原值" : "恢复原文件元数据"),
                    systemImage: "arrow.counterclockwise"
                )
            }
            .disabled(saving)
        } footer: {
            Text(bookDockText("仅更新当前编辑草稿，点击右上角「保存」后生效。"))
        }
    }

    @ViewBuilder
    private func fieldRestoreButton(for field: BookMetadataSourceField) -> some View {
        if let source = metadataSource,
           allowedSourceFields.contains(field),
           source.canRestore(field, current: draftValue(for: field)) {
            Button {
                restoreFieldFromSource(field)
            } label: {
                Image(systemName: "arrow.uturn.backward.circle")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            .buttonStyle(.plain)
            .disabled(saving)
            .accessibilityLabel(bookDockText(source.isShared ? "恢复为共享库原值" : "恢复为原文件值"))
        }
    }

    private func draftValue(for field: BookMetadataSourceField) -> String {
        switch field {
        case .title: title
        case .authors: authorsText
        case .description: descriptionText
        case .publisher: publisher
        case .published: published
        case .language: language
        case .isbn: isbn
        case .subjects: subjectsText
        case .series: series
        case .seriesIndex: seriesIndexText
        }
    }

    private func setDraftValue(_ value: String, for field: BookMetadataSourceField) {
        switch field {
        case .title: title = value
        case .authors: authorsText = value
        case .description: descriptionText = value
        case .publisher: publisher = value
        case .published: published = value
        case .language: language = value
        case .isbn: isbn = value
        case .subjects: subjectsText = value
        case .series: series = value
        case .seriesIndex: seriesIndexText = value
        }
    }

    private func restoreFieldFromSource(_ field: BookMetadataSourceField) {
        guard let source = metadataSource else { return }
        setDraftValue(source.textValue(for: field), for: field)
    }

    private func restoreAllFromSource() {
        guard let source = metadataSource else { return }
        for field in allowedSourceFields {
            setDraftValue(source.textValue(for: field), for: field)
        }
    }

    private func preloadLookupProviders() async {
        guard usingServer, let server = model.server else {
            lookupProviders = resolveMetadataLookupProviders(usingServer: false, server: nil, config: nil, sources: [])
            return
        }
        async let config = try? server.cachedMetadataConfiguration()
        async let sources = try? server.cachedMetadataSources()
        let (resolvedConfig, resolvedSources) = await (config, sources)
        let sourceList = resolvedSources ?? []
        lookupProviders = resolveMetadataLookupProviders(
            usingServer: true,
            server: server,
            config: resolvedConfig,
            sources: sourceList
        )
        for source in sourceList where source.hasIcon {
            let pid = "personal:\(source.sourceId)"
            if let cached = server.cachedMetadataSourceIconValue(source.sourceId), let img = UIImage(data: cached) {
                lookupPersonalIcons[pid] = img
            }
        }
        let missingIcons = sourceList.filter { $0.hasIcon && lookupPersonalIcons["personal:\($0.sourceId)"] == nil }
        guard !missingIcons.isEmpty else { return }
        await withTaskGroup(of: (String, UIImage?).self) { group in
            for source in missingIcons {
                let sourceId = source.sourceId
                let pid = "personal:\(sourceId)"
                group.addTask {
                    let data = try? await server.cachedMetadataSourceIcon(sourceId)
                    return (pid, data.flatMap(UIImage.init(data:)))
                }
            }
            for await (pid, img) in group {
                if let img {
                    lookupPersonalIcons[pid] = img
                }
            }
        }
    }

    private func loadMetadataSource() async {
        do {
            if let sharedEdit {
                metadataSource = try await sharedEdit.connection.catalogVersionMetadataSource(
                    libraryID: sharedEdit.libraryID,
                    workID: sharedEdit.work.id,
                    versionID: sharedEdit.version.id
                )
            } else {
                switch book {
                case .server(let serverBook, _):
                    if let server = model.server {
                        metadataSource = try await server.bookMetadataSource(serverBook.id)
                    }
                case .device(let deviceBook, _):
                    metadataSource = BookMetadataSource.fromDeviceBook(deviceBook)
                }
            }
        } catch {
            // Source restoration is an optional enhancement; keep editing available if unavailable.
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
        if let value = selection.authors, !value.isEmpty { authorsText = value.joined(separator: "、") }
        if let value = selection.description { descriptionText = value }
        if !isCollectedShared {
            if let value = selection.publisher { publisher = value }
            if let value = selection.published { published = value }
            if let value = selection.language { language = value }
            if let value = selection.isbn { isbn = value }
            if let value = selection.series { series = value }
            if let value = selection.seriesIndex { seriesIndexText = value }
            if let value = selection.subjects, !value.isEmpty {
                subjectsText = value.joined(separator: ", ")
            }
            if let data = selection.coverData,
               let image = UIImage(data: data),
               let jpeg = image.jpegData(compressionQuality: 0.9),
               let url = try? writeTempCover(jpeg) {
                previewCoverImage = image
                coverChange = .set(url)
            }
        }
        if let cat = selection.category?.trimmingCharacters(in: .whitespacesAndNewlines), !cat.isEmpty {
            categoryPath = [cat]
        }
        if let newTags = selection.tags, !newTags.isEmpty {
            for tag in newTags {
                let clean = tag.trimmingCharacters(in: .whitespacesAndNewlines)
                if !clean.isEmpty && !tags.contains(clean) {
                    tags.append(clean)
                }
            }
        }
        if selection.coverDownloadFailed {
            noticeMessage = bookDockText("封面下载失败，其他所选字段已填充到草稿。")
        } else {
            noticeMessage = nil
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
        guard !trimmedTitle.isEmpty, !isDescriptionOversized, !saving else { return }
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

        let authors = authorsText == initialAuthors.joined(separator: "、") ? initialAuthors : splitList(authorsText)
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
                let result = try await model.updateBookMetadata(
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
                onSaved(result.undo)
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
    var category: String?
    var tags: [String]?
    var coverData: Data?
    var coverDownloadFailed: Bool = false
}

@MainActor
private final class LookupCoverMemoryCache {
    static let shared = LookupCoverMemoryCache()
    private var entries: [String: Data] = [:]
    private var order: [String] = []
    private let limit = 40

    func data(for key: String) -> Data? {
        entries[key]
    }

    func store(_ data: Data, for key: String) {
        if entries[key] == nil {
            order.append(key)
        }
        entries[key] = data
        while order.count > limit {
            let evicted = order.removeFirst()
            entries.removeValue(forKey: evicted)
        }
    }

    static func key(provider: String, url: URL, account: ServerAccount?, direct: Bool) -> String {
        let scope = account.map(MetadataSecrets.accountScope) ?? "device"
        return ReadingContent.hash([scope, provider, url.absoluteString, direct ? "direct" : "gateway"])
    }
}

private enum MetadataLookupPrefs {
    private static let providerKey = "bd.ios.metadataLookup.provider"
    private static let weReadScopeKey = "bd.ios.metadataLookup.weReadScope"
    private static let replaceKey = "bd.ios.metadataLookup.replaceExisting"
    private static let updateCoverKey = "bd.ios.metadataLookup.updateCover"

    static var lastProvider: String? {
        get { UserDefaults.standard.string(forKey: providerKey) }
        set { UserDefaults.standard.set(newValue, forKey: providerKey) }
    }

    static var weReadScope: String {
        get { UserDefaults.standard.string(forKey: weReadScopeKey) == "ebooks" ? "ebooks" : "all" }
        set { UserDefaults.standard.set(newValue, forKey: weReadScopeKey) }
    }

    static var replaceExisting: Bool {
        get { UserDefaults.standard.bool(forKey: replaceKey) }
        set { UserDefaults.standard.set(newValue, forKey: replaceKey) }
    }

    static func updateCover(default defaultValue: Bool) -> Bool {
        guard UserDefaults.standard.object(forKey: updateCoverKey) != nil else { return defaultValue }
        return UserDefaults.standard.bool(forKey: updateCoverKey)
    }

    static func setUpdateCover(_ value: Bool) {
        UserDefaults.standard.set(value, forKey: updateCoverKey)
    }
}

struct BookMetadataLookupSheet: View {
    fileprivate struct UnifiedCandidate: Identifiable, Hashable {
        static func == (lhs: Self, rhs: Self) -> Bool { lhs.id == rhs.id }
        func hash(into hasher: inout Hasher) { hasher.combine(id) }
        let id: String
        let rawId: String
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
        let category: String?
        let tags: [String]?
        let deviceCandidate: DeviceMetadataLookup.Candidate?

        let personalGrant: MetadataDeviceGrant?
        let account: ServerAccount?

        init(server candidate: MetadataSearchCandidate, personalGrant: MetadataDeviceGrant? = nil, account: ServerAccount? = nil,
             subjects: [String]? = nil, deviceCandidate: DeviceMetadataLookup.Candidate? = nil) {
            self.personalGrant = personalGrant
            self.account = account
            self.id = "\(candidate.provider):\(candidate.id)"
            self.rawId = candidate.id
            self.provider = candidate.provider
            self.title = candidate.title
            self.authors = candidate.authors
            self.description = candidate.description
            self.publisher = candidate.publisher
            self.published = candidate.published
            self.isbn = candidate.isbn
            self.language = candidate.language
            self.coverURL = candidate.coverUrl.flatMap(URL.init(string:))
            self.sourceURL = URL(string: candidate.sourceUrl).flatMap {
                ["http", "https"].contains($0.scheme?.lowercased() ?? "") && $0.host != nil ? $0 : nil
            }
            self.series = candidate.series
            self.seriesIndex = candidate.seriesIndex
            self.subjects = subjects
            self.category = candidate.category
            self.tags = candidate.tags
            self.deviceCandidate = deviceCandidate
        }

        init(device candidate: DeviceMetadataLookup.Candidate, account: ServerAccount? = nil) {
            self.personalGrant = nil
            self.account = account
            self.id = "\(candidate.provider.rawValue):\(candidate.id)"
            self.rawId = candidate.id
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
            self.category = candidate.category
            self.tags = candidate.tags.isEmpty ? nil : candidate.tags
            self.deviceCandidate = candidate
        }

        var asServerCandidate: MetadataSearchCandidate {
            MetadataSearchCandidate(
                id: rawId,
                provider: provider,
                title: title,
                authors: authors,
                description: description,
                publisher: publisher,
                published: published,
                isbn: isbn,
                language: language,
                coverUrl: coverURL?.absoluteString,
                sourceUrl: sourceURL?.absoluteString ?? "",
                series: series,
                seriesIndex: seriesIndex,
                category: category,
                tags: tags
            )
        }

        /// Merge non-empty detail fields onto the search result so partial detail responses
        /// (especially from personal sources) never erase fields already returned by search.
        func merging(detail: MetadataSearchCandidate, deviceDetail: DeviceMetadataLookup.Candidate? = nil) -> UnifiedCandidate {
            func pick(_ primary: String?, _ fallback: String?) -> String? {
                if let text = primary?.trimmingCharacters(in: .whitespacesAndNewlines), !text.isEmpty { return primary }
                return fallback
            }
            let detailTitle = detail.title.trimmingCharacters(in: .whitespacesAndNewlines)
            let mergedSource: String = {
                if detail.sourceUrl == "https://weread.qq.com/" || detail.sourceUrl.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    return sourceURL?.absoluteString ?? detail.sourceUrl
                }
                return detail.sourceUrl
            }()
            let merged = MetadataSearchCandidate(
                id: rawId,
                provider: provider,
                title: detailTitle.isEmpty ? title : detail.title,
                authors: detail.authors.isEmpty ? authors : detail.authors,
                description: pick(detail.description, description),
                publisher: pick(detail.publisher, publisher),
                published: pick(detail.published, published),
                isbn: pick(detail.isbn, isbn),
                language: pick(detail.language, language),
                coverUrl: pick(detail.coverUrl, coverURL?.absoluteString),
                sourceUrl: mergedSource,
                series: pick(detail.series, series),
                seriesIndex: pick(detail.seriesIndex, seriesIndex),
                category: pick(detail.category, category),
                tags: (detail.tags?.isEmpty == false) ? detail.tags : tags
            )
            var coverCandidate = deviceDetail ?? deviceCandidate
            coverCandidate?.coverURL = merged.coverUrl.flatMap(URL.init(string:))
            let detailSubjects = deviceDetail?.metadata.subjects
            let mergedSubjects = detailSubjects?.isEmpty == false ? detailSubjects : subjects
            return UnifiedCandidate(server: merged, personalGrant: personalGrant, account: account,
                                    subjects: mergedSubjects, deviceCandidate: coverCandidate)
        }
    }

    fileprivate enum Execution: String {
        case direct, gateway

        var label: String {
            bookDockText(self == .direct ? "手机直连" : "通过服务器查询")
        }
    }

    private struct SearchSnapshot {
        let results: [UnifiedCandidate]
        let execution: Execution
        let date = Date()
    }

    @Bindable var model: AppModel
    let initialQuery: String
    let currentDraft: MetadataLookupDraft
    let limited: Bool
    let onApply: (MetadataLookupSelection) -> Void

    @Environment(\.dismiss) private var dismiss

    @State private var query: String
    @State private var selectedProvider: String
    @State private var weReadScope: String
    @State private var providers: [MetadataLookupProviderOption] = []
    @State private var personalIcons: [String: UIImage] = [:]
    @State private var results: [UnifiedCandidate] = []
    @State private var searchSnapshots: [String: SearchSnapshot] = [:]
    @State private var execution: Execution?
    @State private var hasLoadedInitial = false
    @State private var searched = false
    @State private var searching = false
    @State private var loadingDetailID: String?
    @State private var selectedDetail: UnifiedCandidate?
    @State private var detailFallbackNotice: String?
    @State private var searchError: String?

    @State private var searchTask: Task<Void, Never>?
    @State private var detailTask: Task<Void, Never>?
    @State private var searchGeneration = 0
    @State private var detailGeneration = 0

    private let isPreviewSeeded: Bool

    init(
        model: AppModel,
        initialQuery: String,
        initialProvider: String? = nil,
        currentDraft: MetadataLookupDraft? = nil,
        limited: Bool = false,
        onApply: @escaping (MetadataLookupSelection) -> Void
    ) {
        self.model = model
        self.initialQuery = initialQuery
        self.currentDraft = currentDraft ?? MetadataLookupDraft(
            title: initialQuery, authors: [], description: "", categoryPath: nil, tags: [],
            publisher: "", published: "", language: "", isbn: "", series: "", seriesIndex: "", subjects: [], hasCover: false
        )
        self.limited = limited
        self.onApply = onApply
        self.isPreviewSeeded = false
        _query = State(initialValue: initialQuery)
        _selectedProvider = State(initialValue: initialProvider ?? MetadataLookupPrefs.lastProvider ?? "douban")
        _weReadScope = State(initialValue: MetadataLookupPrefs.weReadScope)
    }

    fileprivate init(
        model: AppModel,
        initialQuery: String,
        currentDraft: MetadataLookupDraft? = nil,
        limited: Bool = false,
        previewProviders: [MetadataLookupProviderOption],
        previewResults: [UnifiedCandidate],
        onApply: @escaping (MetadataLookupSelection) -> Void
    ) {
        self.model = model
        self.initialQuery = initialQuery
        self.currentDraft = currentDraft ?? MetadataLookupDraft(
            title: initialQuery, authors: [], description: "", categoryPath: nil, tags: [],
            publisher: "", published: "", language: "", isbn: "", series: "", seriesIndex: "", subjects: [], hasCover: false
        )
        self.limited = limited
        self.onApply = onApply
        self.isPreviewSeeded = true
        _query = State(initialValue: initialQuery)
        _selectedProvider = State(initialValue: previewProviders.first?.id ?? "douban")
        _weReadScope = State(initialValue: "all")
        _providers = State(initialValue: previewProviders)
        _results = State(initialValue: previewResults)
        _searched = State(initialValue: !previewResults.isEmpty)
        _hasLoadedInitial = State(initialValue: true)
    }

    private var usingServer: Bool {
        model.isConnected && model.server != nil
    }

    var body: some View {
        NavigationStack {
            lookupContent
            .navigationTitle(bookDockText("在线刮削"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) {
                        dismiss()
                    }
                }
            }
            .task {
                // Guard against SwiftUI NavigationStack re-running .task when popping back from detail view.
                guard !isPreviewSeeded, !hasLoadedInitial else { return }
                hasLoadedInitial = true
                await loadProviders()
                if !query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    startSearch(force: false)
                }
            }
            .onDisappear {
                // Only cancel in-flight tasks when the sheet itself is dismissed (not on navigation push).
                if selectedDetail == nil {
                    searchTask?.cancel()
                    detailTask?.cancel()
                }
            }
            .onChange(of: model.server?.account) { _, _ in
                searchTask?.cancel()
                detailTask?.cancel()
                results = []
                searchSnapshots = [:]
                execution = nil
                selectedDetail = nil
                personalIcons = [:]
                loadingDetailID = nil
                searching = false
                searched = false
                searchError = nil
                Task { await loadProviders() }
            }
            .navigationDestination(item: $selectedDetail) { candidate in
                MetadataLookupDetailView(
                    model: model,
                    candidate: candidate,
                    currentDraft: currentDraft,
                    limited: limited,
                    usingServer: usingServer,
                    fallbackNotice: detailFallbackNotice
                ) { selection in
                    onApply(selection)
                    dismiss()
                }
            }
        }
        .tint(.primary)
    }

    private var lookupContent: some View {
        VStack(spacing: 0) {
            inlineSearchBar
            providerStrip
            weReadScopePicker
            if let execution {
                Text(execution.label)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal)
                    .padding(.bottom, 6)
            }
            Divider()
            resultsContent
        }
    }

    private var inlineSearchBar: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass")
                .font(.subheadline)
                .foregroundStyle(.secondary)
            TextField(bookDockText("输入书名、作者或 ISBN"), text: $query)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .submitLabel(.search)
                .onSubmit {
                    startSearch(force: true)
                }
            if !query.isEmpty {
                Button {
                    query = ""
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.subheadline)
                        .foregroundStyle(.tertiary)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(bookDockText("清空"))
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 9)
        .background(Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .padding(.bottom, 2)
    }

    @ViewBuilder
    private var weReadScopePicker: some View {
        if selectedProvider == "weread" {
            Picker(bookDockText("范围"), selection: $weReadScope) {
                Text(bookDockText("全部")).tag("all")
                Text(bookDockText("仅电子书")).tag("ebooks")
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, 16)
            .padding(.bottom, 10)
            .onChange(of: weReadScope) { _, next in
                MetadataLookupPrefs.weReadScope = next
                if !query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    startSearch(force: false)
                }
            }
        }
    }

    private var providerStrip: some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(providers) { option in
                        let isSelected = selectedProvider == option.id
                        Button {
                            guard selectedProvider != option.id else { return }
                            selectedProvider = option.id
                            MetadataLookupPrefs.lastProvider = option.id
                            if !query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                                startSearch(force: false)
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
                        .id(option.id)
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
            }
            .onAppear {
                proxy.scrollTo(selectedProvider, anchor: .center)
            }
            .onChange(of: providers.count) { _, _ in
                proxy.scrollTo(selectedProvider, anchor: .center)
            }
        }
    }

    @ViewBuilder
    private var resultsContent: some View {
        if searching {
            List(0..<5, id: \.self) { _ in
                HStack(alignment: .top, spacing: 12) {
                    RoundedRectangle(cornerRadius: 6, style: .continuous)
                        .fill(Color(.tertiarySystemFill))
                        .frame(width: 46, height: 64)
                    VStack(alignment: .leading, spacing: 6) {
                        Text("书名占位文本示例标题")
                            .font(.body.weight(.medium))
                        Text("作者名占位")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                        Text("出版社 · 2024")
                            .font(.caption)
                            .foregroundStyle(.tertiary)
                    }
                }
                .padding(.vertical, 4)
                .redacted(reason: .placeholder)
            }
            .listStyle(.plain)
            .disabled(true)
        } else if let searchError {
            ContentUnavailableView {
                Label(bookDockText("搜索失败"), systemImage: "exclamationmark.triangle")
            } description: {
                Text(searchError)
            } actions: {
                Button(bookDockText("重试")) {
                    startSearch(force: true)
                }
                .buttonStyle(.borderedProminent)
                .tint(.blue)
            }
        } else if results.isEmpty {
            ContentUnavailableView {
                Label(
                    bookDockText(searched ? "未找到匹配结果" : "输入关键词并搜索"),
                    systemImage: searched ? "magnifyingglass" : "sparkles"
                )
            } description: {
                Text(bookDockText(searched ? "尝试简化书名或切换刮削源" : "支持从内置源或已安装的个人刮削源获取书籍详情和封面。"))
            }
        } else {
            List(results) { item in
                let isLoadingItem = loadingDetailID == item.id
                Button {
                    startOpenCandidate(item)
                } label: {
                    HStack(alignment: .top, spacing: 12) {
                        LookupCandidateThumbnail(
                            url: item.coverURL,
                            provider: item.provider,
                            server: item.deviceCandidate == nil && item.personalGrant == nil ? model.server : nil,
                            directPersonal: item.personalGrant != nil,
                            account: item.account,
                            deviceCandidate: item.deviceCandidate
                        )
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

                            if let desc = item.description?.trimmingCharacters(in: .whitespacesAndNewlines), !desc.isEmpty {
                                Text(desc)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }
                        }

                        Spacer(minLength: 4)
                        if isLoadingItem {
                            ProgressView()
                                .controlSize(.small)
                                .padding(.top, 4)
                        } else {
                            Image(systemName: "chevron.right")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.tertiary)
                                .padding(.top, 4)
                        }
                    }
                    .padding(.vertical, 4)
                }
                .buttonStyle(.plain)
            }
            .listStyle(.plain)
            .refreshable {
                startSearch(force: true)
            }
        }
    }

    private func applyProviders(
        config: MetadataLookupConfiguration?,
        sources: [PersonalMetadataSource],
        server: BookDockServer?
    ) {
        let list = resolveMetadataLookupProviders(
            usingServer: usingServer,
            server: server,
            config: config,
            sources: sources
        )
        for option in list where option.isPersonal && option.hasIcon {
            let id = String(option.id.dropFirst("personal:".count))
            if option.isDevicePersonal {
                personalIcons[option.id] = (try? DevicePersonalMetadataPackage.load(id))?.icon.flatMap(UIImage.init(data:))
            } else if let server, let account = server.account {
                personalIcons[option.id] = server.cachedMetadataSourceIconValue(id).flatMap(UIImage.init(data:))
                Task {
                    if let data = try? await server.cachedMetadataSourceIcon(id),
                       model.server === server, server.account == account,
                       providers.contains(where: { $0.id == option.id && !$0.isDevicePersonal }) {
                        personalIcons[option.id] = UIImage(data: data)
                    }
                }
            }
        }
        providers = list
        if !providers.contains(where: { $0.id == selectedProvider }) {
            selectedProvider = providers.first?.id ?? "douban"
        }
    }

    private func loadProviders() async {
        guard usingServer, let server = model.server, let account = server.account else {
            applyProviders(config: nil, sources: [], server: nil)
            return
        }

        // Render cached providers immediately on frame 0 if available, then revalidate silently.
        if server.cachedMetadataConfigurationValue != nil || server.cachedMetadataSourcesValue != nil {
            applyProviders(
                config: server.cachedMetadataConfigurationValue,
                sources: server.cachedMetadataSourcesValue ?? [],
                server: server
            )
        }

        async let fetchedConfig = try? server.cachedMetadataConfiguration()
        async let fetchedSources = try? server.cachedMetadataSources()
        let (config, sources) = await (fetchedConfig, fetchedSources)
        guard !Task.isCancelled, model.server === server, server.account == account else { return }
        applyProviders(config: config, sources: sources ?? [], server: server)
    }

    private func startSearch(force: Bool) {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }

        searchTask?.cancel()
        detailTask?.cancel()
        loadingDetailID = nil
        detailFallbackNotice = nil
        searchError = nil

        let targetProvider = selectedProvider
        let isDevicePersonal = providers.first(where: { $0.id == targetProvider })?.isDevicePersonal == true
        let targetScope = targetProvider == "weread" ? weReadScope : nil
        let server = model.server
        let account = server?.account
        let cacheKey = [targetProvider, targetScope ?? "", trimmed].joined(separator: "|")
        searchGeneration += 1
        let gen = searchGeneration
        if !force, let cached = searchSnapshots[cacheKey], Date().timeIntervalSince(cached.date) < 30 {
            results = cached.results
            execution = cached.execution
            searched = true
            searching = false
            return
        }

        execution = nil
        results = []
        searched = false
        searching = true

        searchTask = Task {
            do {
                let mapped: [UnifiedCandidate]
                let selectedExecution: Execution
                if let provider = DeviceMetadataLookup.Provider(rawValue: targetProvider) {
                    let requiresKey = provider == .weread || provider == .googlebooks
                    let local = MetadataSourceOwner.usesDeviceKey(provider, account: account)
                    let grant = if requiresKey && !local, let server, account != nil {
                        try await MetadataSecrets.grant(provider: targetProvider, server: server)
                    } else { nil as MetadataDeviceGrant? }
                    guard model.server?.account == account else { throw CancellationError() }
                    if !requiresKey || local || grant != nil {
                        selectedExecution = .direct
                        execution = selectedExecution
                        let found = try await DeviceMetadataLookup.shared.search(
                            trimmed, in: provider, weReadScope: targetScope, grant: grant
                        )
                        mapped = found.map { UnifiedCandidate(device: $0, account: grant == nil ? nil : account) }
                    } else if let server, account != nil {
                        selectedExecution = .gateway
                        execution = selectedExecution
                        let found = try await server.searchMetadata(provider: targetProvider, query: trimmed, weReadScope: targetScope)
                        mapped = found.map { UnifiedCandidate(server: $0, account: account) }
                    } else {
                        throw DeviceMetadataError.missingKey(provider)
                    }
                } else if targetProvider.hasPrefix("personal:") {
                    let sourceID = String(targetProvider.dropFirst("personal:".count))
                    if isDevicePersonal {
                        let package = try DevicePersonalMetadataPackage.load(sourceID)
                        let grant = MetadataDeviceGrant(expiresAt: .greatestFiniteMagnitude,
                            variables: package.values,
                            entry: try package.entry, repository: package.source.repository)
                        selectedExecution = .direct
                        execution = selectedExecution
                        let found: [MetadataSearchCandidate] = try await PersonalMetadataEngine().lookup(grant, provider: targetProvider, query: trimmed)
                        mapped = found.map { UnifiedCandidate(server: $0, personalGrant: grant) }
                    } else if let server, account != nil {
                        let grant = try await MetadataSecrets.grant(provider: targetProvider, server: server)
                        guard model.server?.account == account else { throw CancellationError() }
                        if let grant, grant.entry != nil {
                            selectedExecution = .direct
                            execution = selectedExecution
                            let found: [MetadataSearchCandidate] = try await PersonalMetadataEngine().lookup(grant, provider: targetProvider, query: trimmed)
                            mapped = found.map { UnifiedCandidate(server: $0, personalGrant: grant, account: account) }
                        } else {
                            selectedExecution = .gateway
                            execution = selectedExecution
                            let found = try await server.searchMetadata(provider: targetProvider, query: trimmed)
                            mapped = found.map { UnifiedCandidate(server: $0, account: account) }
                        }
                    } else {
                        throw DeviceMetadataError.unavailable
                    }
                } else {
                    throw DeviceMetadataError.invalidInput
                }
                guard !Task.isCancelled, searchGeneration == gen, model.server?.account == account else { return }
                if searchSnapshots.count >= 12 { searchSnapshots.removeAll() }
                searchSnapshots[cacheKey] = SearchSnapshot(results: mapped, execution: selectedExecution)
                results = mapped
                searched = true
                searching = false
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled, searchGeneration == gen else { return }
                searching = false
                searched = true
                searchError = BookDockServer.userFacingMessage(for: error)
            }
        }
    }

    private func startOpenCandidate(_ item: UnifiedCandidate) {
        let option = providers.first(where: { $0.id == item.provider })
        let needsDetail = ["douban", "weread", "qidian"].contains(item.provider)
            || (option?.isPersonal == true && option?.hasDetail == true)

        if !needsDetail {
            detailFallbackNotice = nil
            selectedDetail = item
            return
        }

        detailTask?.cancel()
        detailGeneration += 1
        let gen = detailGeneration
        loadingDetailID = item.id
        detailFallbackNotice = nil
        let useServer = usingServer
        let server = model.server

        detailTask = Task {
            do {
                guard item.account == nil || model.server?.account == item.account else { throw CancellationError() }
                let resolved: UnifiedCandidate
                if let deviceCandidate = item.deviceCandidate {
                    let detailed = try await DeviceMetadataLookup.shared.detail(for: deviceCandidate)
                    resolved = item.merging(detail: UnifiedCandidate(device: detailed).asServerCandidate, deviceDetail: detailed)
                } else if let grant = item.personalGrant {
                    let detailed: MetadataSearchCandidate = try await PersonalMetadataEngine().lookup(
                        grant, provider: item.provider, query: item.rawId, detail: true
                    )
                    resolved = item.merging(detail: detailed)
                } else if useServer, let server {
                    let detailed = try await server.metadataDetail(provider: item.provider, id: item.rawId)
                    resolved = detailed.map { item.merging(detail: $0) } ?? item
                } else {
                    resolved = item
                }
                guard !Task.isCancelled, detailGeneration == gen,
                      item.account == nil || model.server?.account == item.account else { return }
                loadingDetailID = nil
                selectedDetail = resolved
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled, detailGeneration == gen else { return }
                loadingDetailID = nil
                detailFallbackNotice = bookDockText("获取完整详情失败，已展示搜索摘要。")
                selectedDetail = item
            }
        }
    }
}

private struct LookupCandidateThumbnail: View {
    let url: URL?
    let provider: String
    let server: BookDockServer?
    let directPersonal: Bool
    let account: ServerAccount?
    let deviceCandidate: DeviceMetadataLookup.Candidate?

    @State private var image: UIImage?

    private var cacheKey: String? {
        url.map { LookupCoverMemoryCache.key(provider: provider, url: $0, account: account,
                                             direct: directPersonal || deviceCandidate != nil) }
    }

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
        .task(id: cacheKey) {
            image = nil
            guard let url, let cacheKey else { return }
            if let cached = LookupCoverMemoryCache.shared.data(for: cacheKey),
               let loaded = await DiskImageCache.decodeThumbnailAsync(data: cached, maxPixelSize: 360) {
                image = loaded
                return
            }
            let data: Data?
            if let server, account == nil || server.account == account {
                data = try? await server.metadataCover(provider: provider, url: url)
            } else if directPersonal {
                data = try? await PersonalMetadataEngine.cover(url)
            } else if let deviceCandidate {
                data = try? await DeviceMetadataLookup.shared.cover(for: deviceCandidate)
            } else {
                data = nil
            }
            if !Task.isCancelled, let data,
               let loaded = await DiskImageCache.decodeThumbnailAsync(data: data, maxPixelSize: 360) {
                LookupCoverMemoryCache.shared.store(data, for: cacheKey)
                image = loaded
            }
        }
    }
}

private struct MetadataLookupDetailView: View {
    private struct MetaCell: Identifiable {
        let id: String
        let label: String
        let value: String
    }

    @Bindable var model: AppModel
    let candidate: BookMetadataLookupSheet.UnifiedCandidate
    let currentDraft: MetadataLookupDraft
    let limited: Bool
    let usingServer: Bool
    let fallbackNotice: String?
    let onApply: (MetadataLookupSelection) -> Void

    @State private var replaceExisting: Bool
    @State private var applyCover: Bool
    @State private var applying = false

    init(
        model: AppModel,
        candidate: BookMetadataLookupSheet.UnifiedCandidate,
        currentDraft: MetadataLookupDraft,
        limited: Bool,
        usingServer: Bool,
        fallbackNotice: String?,
        onApply: @escaping (MetadataLookupSelection) -> Void
    ) {
        self.model = model
        self.candidate = candidate
        self.currentDraft = currentDraft
        self.limited = limited
        self.usingServer = usingServer
        self.fallbackNotice = fallbackNotice
        self.onApply = onApply
        _replaceExisting = State(initialValue: MetadataLookupPrefs.replaceExisting)
        _applyCover = State(initialValue: !limited && candidate.coverURL != nil && MetadataLookupPrefs.updateCover(default: !currentDraft.hasCover))
    }

    private func shouldApplyText(_ candidateValue: String?, current: String, exact: Bool = false) -> Bool {
        guard let raw = candidateValue, !raw.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return false }
        let currentTrimmed = current.trimmingCharacters(in: .whitespacesAndNewlines)
        let differs = exact ? (raw != current) : (raw.trimmingCharacters(in: .whitespacesAndNewlines) != currentTrimmed)
        return differs && (replaceExisting || currentTrimmed.isEmpty)
    }

    private func shouldApplyList(_ candidateValues: [String]?, current: [String]) -> Bool {
        guard let candidateValues else { return false }
        let cleanCandidate = candidateValues.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
        guard !cleanCandidate.isEmpty else { return false }
        let cleanCurrent = current.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
        return cleanCandidate != cleanCurrent && (replaceExisting || cleanCurrent.isEmpty)
    }

    private var shouldApplyCategory: Bool {
        guard let raw = candidate.category?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty else { return false }
        let currentEmpty = currentDraft.categoryPath?.isEmpty ?? true
        return currentDraft.categoryPath != [raw] && (replaceExisting || currentEmpty)
    }

    private var shouldApplyTags: Bool {
        guard let tags = candidate.tags else { return false }
        return tags.contains { tag in
            let clean = tag.trimmingCharacters(in: .whitespacesAndNewlines)
            return !clean.isEmpty && !currentDraft.tags.contains(clean)
        }
    }

    private var willApplyCover: Bool {
        !limited && applyCover && candidate.coverURL != nil
    }

    private var applicableFieldCount: Int {
        var count = willApplyCover ? 1 : 0
        if shouldApplyText(candidate.title, current: currentDraft.title) { count += 1 }
        if shouldApplyList(candidate.authors, current: currentDraft.authors) { count += 1 }
        if shouldApplyText(candidate.description, current: currentDraft.description, exact: true) { count += 1 }
        if shouldApplyCategory { count += 1 }
        if shouldApplyTags { count += 1 }
        if !limited {
            if shouldApplyText(candidate.publisher, current: currentDraft.publisher) { count += 1 }
            if shouldApplyText(candidate.published, current: currentDraft.published) { count += 1 }
            if shouldApplyText(candidate.language, current: currentDraft.language) { count += 1 }
            if shouldApplyText(candidate.isbn, current: currentDraft.isbn) { count += 1 }
            if shouldApplyText(candidate.series, current: currentDraft.series)
                || shouldApplyText(candidate.seriesIndex, current: currentDraft.seriesIndex) { count += 1 }
            if shouldApplyList(candidate.subjects, current: currentDraft.subjects) { count += 1 }
        }
        return count
    }

    private var metaCells: [MetaCell] {
        guard !limited else { return [] }
        var cells: [MetaCell] = []
        if let publisher = candidate.publisher?.trimmingCharacters(in: .whitespacesAndNewlines), !publisher.isEmpty {
            cells.append(MetaCell(id: "publisher", label: bookDockText("出版社"), value: publisher))
        }
        if let published = candidate.published?.trimmingCharacters(in: .whitespacesAndNewlines), !published.isEmpty {
            cells.append(MetaCell(id: "published", label: bookDockText("出版日期"), value: published))
        }
        if let isbn = candidate.isbn?.trimmingCharacters(in: .whitespacesAndNewlines), !isbn.isEmpty {
            cells.append(MetaCell(id: "isbn", label: "ISBN", value: isbn))
        }
        if let language = candidate.language?.trimmingCharacters(in: .whitespacesAndNewlines), !language.isEmpty {
            cells.append(MetaCell(id: "language", label: bookDockText("语言"), value: language))
        }
        if let series = candidate.series?.trimmingCharacters(in: .whitespacesAndNewlines), !series.isEmpty {
            let display = if let idx = candidate.seriesIndex?.trimmingCharacters(in: .whitespacesAndNewlines), !idx.isEmpty {
                "\(series) (\(idx))"
            } else { series }
            cells.append(MetaCell(id: "series", label: bookDockText("系列"), value: display))
        }
        if let subjects = candidate.subjects, !subjects.isEmpty {
            cells.append(MetaCell(id: "subjects", label: bookDockText("书籍主题"), value: subjects.joined(separator: "、")))
        }
        return cells
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                if let fallbackNotice {
                    HStack(spacing: 8) {
                        Image(systemName: "exclamationmark.triangle")
                            .foregroundStyle(.secondary)
                        Text(fallbackNotice)
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                    .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                }

                heroSection

                if !metaCells.isEmpty {
                    metaGridSection
                }

                if let desc = candidate.description?.trimmingCharacters(in: .whitespacesAndNewlines), !desc.isEmpty {
                    descriptionSection(desc)
                }
            }
            .padding(.horizontal, 20)
            .padding(.top, 16)
            .padding(.bottom, 28)
        }
        .background(Color(.systemBackground))
        .navigationTitle(bookDockText("结果详情"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if let sourceURL = candidate.sourceURL {
                ToolbarItem(placement: .topBarTrailing) {
                    Link(destination: sourceURL) {
                        Image(systemName: "safari")
                    }
                    .accessibilityLabel(bookDockText("查看原网页"))
                }
            }
        }
        .safeAreaInset(edge: .bottom) {
            bottomApplyBar
        }
    }

    private var heroSection: some View {
        HStack(alignment: .top, spacing: 16) {
            LookupCandidateThumbnail(
                url: candidate.coverURL,
                provider: candidate.provider,
                server: candidate.deviceCandidate == nil && candidate.personalGrant == nil ? model.server : nil,
                directPersonal: candidate.personalGrant != nil,
                account: candidate.account,
                deviceCandidate: candidate.deviceCandidate
            )
            .frame(width: 84, height: 118)
            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
            .shadow(color: .black.opacity(0.12), radius: 8, y: 4)

            VStack(alignment: .leading, spacing: 6) {
                Text(candidate.title)
                    .font(.system(.title3, design: .serif, weight: .semibold))
                    .foregroundStyle(.primary)
                    .fixedSize(horizontal: false, vertical: true)

                if !candidate.authors.isEmpty {
                    Text(candidate.authors.joined(separator: "、"))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }

                let subtitle = [candidate.publisher, candidate.published].compactMap { value -> String? in
                    guard let trimmed = value?.trimmingCharacters(in: .whitespacesAndNewlines), !trimmed.isEmpty else { return nil }
                    return trimmed
                }.joined(separator: " · ")
                if !subtitle.isEmpty {
                    Text(subtitle)
                        .font(.caption)
                        .foregroundStyle(.tertiary)
                }

                classificationChips
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    @ViewBuilder
    private var classificationChips: some View {
        let category = candidate.category?.trimmingCharacters(in: .whitespacesAndNewlines)
        let tags = (candidate.tags ?? []).map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
        if (category?.isEmpty == false) || !tags.isEmpty {
            let visibleTags = Array(tags.prefix(4))
            let overflow = max(0, tags.count - visibleTags.count)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    if let category, !category.isEmpty {
                        HStack(spacing: 4) {
                            Image(systemName: "folder")
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                            Text(category)
                        }
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.primary)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 4)
                        .background(Color(.secondarySystemFill), in: RoundedRectangle(cornerRadius: 6, style: .continuous))
                    }
                    ForEach(visibleTags, id: \.self) { tag in
                        Text(tag)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 4)
                            .background(Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 6, style: .continuous))
                    }
                    if overflow > 0 {
                        Text("+\(overflow)")
                            .font(.caption)
                            .foregroundStyle(.tertiary)
                    }
                }
            }
            .padding(.top, 2)
        }
    }

    private var metaGridSection: some View {
        LazyVGrid(columns: [GridItem(.flexible(), alignment: .topLeading), GridItem(.flexible(), alignment: .topLeading)], spacing: 14) {
            ForEach(metaCells) { cell in
                VStack(alignment: .leading, spacing: 3) {
                    Text(cell.label)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    Text(cell.value)
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.primary)
                        .lineLimit(2)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .padding(14)
        .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private func descriptionSection(_ text: String) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(bookDockText("简介"))
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(.secondary)
            Text(text)
                .font(.body)
                .foregroundStyle(.primary)
                .lineSpacing(5)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    private var bottomApplyBar: some View {
        VStack(spacing: 0) {
            Divider()
            HStack(spacing: 14) {
                optionCheckButton(
                    title: bookDockText("覆盖已有"),
                    isSelected: replaceExisting
                ) {
                    replaceExisting.toggle()
                    MetadataLookupPrefs.replaceExisting = replaceExisting
                }

                if !limited && candidate.coverURL != nil {
                    optionCheckButton(
                        title: bookDockText("更新封面"),
                        isSelected: applyCover
                    ) {
                        applyCover.toggle()
                        MetadataLookupPrefs.setUpdateCover(applyCover)
                    }
                }

                Spacer(minLength: 4)

                Button {
                    Task { await applySelected() }
                } label: {
                    if applying {
                        ProgressView()
                            .tint(.white)
                            .frame(minWidth: 64)
                    } else {
                        Text(applicableFieldCount > 0 ? bookDockText("应用（\(applicableFieldCount)）") : bookDockText("已是最新"))
                            .font(.subheadline.weight(.semibold))
                            .frame(minWidth: 64)
                    }
                }
                .buttonStyle(.borderedProminent)
                .buttonBorderShape(.capsule)
                .controlSize(.regular)
                .tint(.blue)
                .disabled(applying || applicableFieldCount == 0)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
        }
        .background(.regularMaterial)
    }

    private func optionCheckButton(title: String, isSelected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 5) {
                Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                    .font(.subheadline)
                    .foregroundStyle(isSelected ? Color.blue : Color.secondary)
                Text(title)
                    .font(.subheadline)
                    .foregroundStyle(.primary)
                    .lineLimit(1)
            }
        }
        .buttonStyle(.plain)
        .disabled(applying)
    }

    private func applySelected() async {
        guard candidate.account == nil || model.server?.account == candidate.account else { return }
        applying = true
        defer { applying = false }

        var coverData: Data?
        var coverDownloadFailed = false
        if willApplyCover, let url = candidate.coverURL {
            let cacheKey = LookupCoverMemoryCache.key(provider: candidate.provider, url: url, account: candidate.account,
                                                      direct: candidate.personalGrant != nil || candidate.deviceCandidate != nil)
            if let cached = LookupCoverMemoryCache.shared.data(for: cacheKey) {
                coverData = cached
            } else {
                do {
                    let loaded: Data
                    if candidate.personalGrant != nil {
                        loaded = try await PersonalMetadataEngine.cover(url)
                    } else if let deviceCandidate = candidate.deviceCandidate {
                        loaded = try await DeviceMetadataLookup.shared.cover(for: deviceCandidate)
                    } else if usingServer, let server = model.server, candidate.account == nil || server.account == candidate.account {
                        loaded = try await server.metadataCover(provider: candidate.provider, url: url)
                    } else {
                        throw DeviceMetadataError.unavailable
                    }
                    coverData = loaded
                    LookupCoverMemoryCache.shared.store(loaded, for: cacheKey)
                } catch {
                    coverDownloadFailed = true
                }
            }
        }

        guard !Task.isCancelled, candidate.account == nil || model.server?.account == candidate.account else { return }
        let applySeries = !limited && (shouldApplyText(candidate.series, current: currentDraft.series)
            || shouldApplyText(candidate.seriesIndex, current: currentDraft.seriesIndex))
        let selection = MetadataLookupSelection(
            title: shouldApplyText(candidate.title, current: currentDraft.title) ? candidate.title : nil,
            authors: shouldApplyList(candidate.authors, current: currentDraft.authors) ? candidate.authors : nil,
            description: shouldApplyText(candidate.description, current: currentDraft.description, exact: true) ? candidate.description : nil,
            publisher: (!limited && shouldApplyText(candidate.publisher, current: currentDraft.publisher)) ? candidate.publisher : nil,
            published: (!limited && shouldApplyText(candidate.published, current: currentDraft.published)) ? candidate.published : nil,
            language: (!limited && shouldApplyText(candidate.language, current: currentDraft.language)) ? candidate.language : nil,
            isbn: (!limited && shouldApplyText(candidate.isbn, current: currentDraft.isbn)) ? candidate.isbn : nil,
            series: applySeries ? candidate.series : nil,
            seriesIndex: applySeries ? candidate.seriesIndex : nil,
            subjects: (!limited && shouldApplyList(candidate.subjects, current: currentDraft.subjects)) ? candidate.subjects : nil,
            category: shouldApplyCategory ? candidate.category : nil,
            tags: shouldApplyTags ? candidate.tags : nil,
            coverData: coverData,
            coverDownloadFailed: coverDownloadFailed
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
        DeviceBook(id: UUID(), title: "三体（精校版）", fileName: "three-body.epub", format: "epub", authors: ["刘慈欣"], fileMetadata: meta),
        readStatus: .reading
    )
    return BookMetadataEditSheet(
        model: .preview(),
        book: book,
        initialAuthors: ["刘慈欣"],
        initialMetadata: meta,
        initialCategoryPath: ["小说", "科幻"],
        initialTags: ["经典重读"]
    ) { _ in }
}

#Preview("刮削 · 搜索结果") {
    let providers: [MetadataLookupProviderOption] = [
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
    let draft = MetadataLookupDraft(
        title: "三体",
        authors: ["刘慈欣"],
        description: "旧版简介内容",
        categoryPath: ["科幻"],
        tags: ["经典重读"],
        publisher: "",
        published: "2008",
        language: "",
        isbn: "",
        series: "",
        seriesIndex: "",
        subjects: [],
        hasCover: false
    )
    return NavigationStack {
        MetadataLookupDetailView(
            model: .preview(),
            candidate: candidate,
            currentDraft: draft,
            limited: false,
            usingServer: false,
            fallbackNotice: nil
        ) { _ in }
    }
    .tint(.primary)
}
#endif
