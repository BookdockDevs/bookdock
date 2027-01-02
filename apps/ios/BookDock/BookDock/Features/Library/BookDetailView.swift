import SwiftUI
import UIKit

struct BookDetailView: View {
    @Bindable var model: AppModel
    let initialBook: LibraryBookItem
    var previewCategoryPath: [String]? = nil
    var previewTags: [String]? = nil
    var previewWordCount: Int? = nil
    var previewSharedWork: BookDockServer.CatalogPage.Work? = nil

    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.undoManager) private var undoManager
    @Environment(\.readerTransitionNamespace) private var readerTransitionNamespace

    @State private var serverDetail: ServerBookDetail?
    @State private var sharedWork: BookDockServer.CatalogPage.Work?
    @State private var sharedWorkAccount: ServerAccount?
    @State private var selectedVersionID: String?
    @State private var sharedEdit: SharedBookEditContext?
    @State private var sharedLoadingFailed = false
    @State private var privateLoadingFailed = false
    @State private var sharedMutation = false
    @State private var pendingSharedAction: SharedAction?
    @State private var loadingDetail = false

    init(
        model: AppModel,
        initialBook: LibraryBookItem,
        previewCategoryPath: [String]? = nil,
        previewTags: [String]? = nil,
        previewWordCount: Int? = nil,
        previewSharedWork: BookDockServer.CatalogPage.Work? = nil
    ) {
        self.model = model
        self.initialBook = initialBook
        self.previewCategoryPath = previewCategoryPath
        self.previewTags = previewTags
        self.previewWordCount = previewWordCount
        self.previewSharedWork = previewSharedWork

        if let server = model.server, let serverBook = initialBook.serverBook {
            if let libraryID = serverBook.sharedLibraryId, let workID = serverBook.sharedLibraryBookId {
                if let cached = server.cachedSharedWork(libraryID: libraryID, workID: workID) {
                    _sharedWork = State(initialValue: cached)
                    _sharedWorkAccount = State(initialValue: server.account)
                }
            } else if let cached = server.cachedBookDetail(for: serverBook.id) {
                _serverDetail = State(initialValue: cached)
            }
        }
    }
    @State private var descriptionExpanded = false
    @State private var descriptionTruncated = false
    @State private var moreInfoExpanded = false
    @State private var coverAccentUIColor: UIColor?
    @State private var coverAccentKey: String?
    @State private var showEditSheet = false
    @State private var showCreateShelfAlert = false
    @State private var newShelfName = ""
    @State private var confirmingDelete = false
    @State private var updatingStatus = false
    @State private var collecting = false
    @State private var collectedVersionIDs: Set<String> = []
    @State private var showNavTitle = false
    @State private var showArchive = false
    @State private var downloadTarget: BookExportTarget?
    @State private var confirmingMigrate = false
    @State private var confirmingDuplicateCleanup = false
    @State private var showTocRebuildSheet = false
    @State private var shareContext: BookShareContext?
    @State private var scopedReviewMenuState: (scope: ReviewScope, state: BookReviewMenuState)?
    @State private var reviewComposeRequestID = 0

    private struct ReviewScope: Hashable {
        let bookID: String
        let connectionID: ObjectIdentifier?
        let instance: URL?
        let userID: String?
    }

    private var reviewScope: ReviewScope {
        let server = book.isDevice ? nil : model.server
        let account = server?.account
        return ReviewScope(bookID: book.id, connectionID: server.map(ObjectIdentifier.init),
                           instance: account?.instance, userID: account?.id)
    }

    private var reviewMenuState: BookReviewMenuState {
        guard let scopedReviewMenuState, scopedReviewMenuState.scope == reviewScope else {
            return BookReviewMenuState()
        }
        return scopedReviewMenuState.state
    }

    private enum SharedAction {
        case deleteWork
        case deleteVersion(BookDockServer.CatalogPage.Version)
        case hideLastVersion(BookDockServer.CatalogPage.Version)
    }

    private var resolvedServerDetail: ServerBookDetail? {
        if let serverDetail { return serverDetail }
        guard let server = model.server, let serverBook = initialBook.serverBook,
              serverBook.sharedLibraryId == nil else { return nil }
        return server.cachedBookDetail(for: serverBook.id)
    }

    private var currentSharedWork: BookDockServer.CatalogPage.Work? {
        if let previewSharedWork { return previewSharedWork }
        if let sharedWorkAccount, sharedWorkAccount == model.server?.account, let sharedWork {
            return sharedWork
        }
        guard let server = model.server,
              let serverBook = initialBook.serverBook,
              let libraryID = serverBook.sharedLibraryId,
              let workID = serverBook.sharedLibraryBookId else { return nil }
        return server.cachedSharedWork(libraryID: libraryID, workID: workID)
    }

    private var selectedVersion: BookDockServer.CatalogPage.Version? {
        guard let work = currentSharedWork else { return nil }
        let wanted = selectedVersionID ?? initialBook.serverBook?.sharedVersionLinkId
        return work.readableVersions.first { $0.id == wanted }
            ?? work.readableVersions.first { $0.id == work.defaultVersionLinkId }
            ?? work.readableVersions.first
    }

    private var book: LibraryBookItem {
        if let work = currentSharedWork, let version = selectedVersion, let initial = initialBook.serverBook,
           let libraryID = initial.sharedLibraryId {
            let revision = initial.sharedVersionLinkId == version.id ? initial.revisionId : nil
            let selected = work.serverBook(for: version, libraryID: libraryID, revisionID: revision)
            let downloaded = model.currentBookItem(for: .server(selected, downloaded: false)).isDownloaded
            return .server(selected, downloaded: downloaded)
        }
        if initialBook.serverBook?.sharedLibraryId == nil, let detail = resolvedServerDetail {
            return model.currentBookItem(for: .server(detail.book, downloaded: initialBook.isDownloaded))
        }
        return model.currentBookItem(for: initialBook)
    }

    private var isEditable: Bool {
        if isSharedBook { return canManageSharedWork && selectedVersion != nil }
        return model.isBookEditable(book)
    }

    private var isSharedBook: Bool {
        initialBook.serverBook?.sharedLibraryId != nil
    }

    private var canManageSharedWork: Bool {
        guard currentSharedWork != nil, let libraryID = initialBook.serverBook?.sharedLibraryId else { return false }
        return model.canManageSharedLibrary(libraryID)
    }

    private var canReadSelectedVersion: Bool {
        guard let work = currentSharedWork, let selectedVersion else { return true }
        return canManageSharedWork || (work.effectiveHidden != true && selectedVersion.status != "unlisted")
    }

    private func shareContextForBook() -> BookShareContext? {
        guard model.isConnected, let server = model.server, let account = server.account,
              let serverBook = book.serverBook, book.deviceBook == nil else { return nil }
        if isSharedBook {
            guard canManageSharedWork, let work = currentSharedWork, let version = selectedVersion,
                  let libraryID = serverBook.sharedLibraryId else { return nil }
            return BookShareContext(
                id: "\(libraryID)|\(version.bookVersionId)",
                versionID: version.bookVersionId,
                libraryID: libraryID,
                title: version.effective?.title ?? work.title,
                versionLabel: versionLabel(version, in: work),
                format: version.format,
                userId: account.id
            )
        }
        guard isEditable, serverBook.source == nil, serverBook.collected != false else { return nil }
        return BookShareContext(
            id: "private|\(serverBook.id)",
            versionID: serverBook.id,
            libraryID: nil,
            title: resolvedServerDetail?.book.title ?? book.title,
            versionLabel: nil,
            format: book.format,
            userId: account.id
        )
    }

    private var alreadyCollected: Bool {
        let collectedHere = book.serverBook?.sharedVersionLinkId.map { collectedVersionIDs.contains($0) } ?? false
        return collectedHere || book.serverBook?.collected == true || book.serverBook?.ownsSource == true
    }

    private var hasToolbarMenu: Bool {
        isEditable || book.serverBook != nil || book.isDevice
    }

    private var coverAccentCacheKey: String {
        let bookID = book.coverBookID ?? book.id
        let coverKey = book.serverBook?.coverKey ?? ""
        return "\(bookID)|\(coverKey)"
    }

    private var ambientTint: Color {
        if let coverAccentUIColor, coverAccentKey == coverAccentCacheKey {
            return CoverDominantColorExtractor.ambientColor(from: coverAccentUIColor, colorScheme: colorScheme)
        }
        return MorandiPalette.palette(for: book.paletteSeed, customID: book.customPaletteId)
            .background(for: colorScheme)
    }

    private var primaryButtonColors: (background: Color, foreground: Color) {
        if let coverAccentUIColor, coverAccentKey == coverAccentCacheKey {
            return CoverDominantColorExtractor.buttonAccent(from: coverAccentUIColor, colorScheme: colorScheme)
        }
        return (Color.primary, Color(.systemBackground))
    }

    private var effectiveAuthors: [String] {
        if let device = book.deviceBook {
            return device.authors ?? device.effectiveMetadata.authors ?? []
        }
        if let authors = isSharedBook ? book.serverBook?.sharedMetadata?.authors : resolvedServerDetail?.authors,
           !authors.isEmpty {
            return authors
        }
        if let author = book.author, !author.isEmpty {
            return [author]
        }
        return []
    }

    private var effectiveMetadata: DeviceBookMetadata {
        if let device = book.deviceBook {
            return device.effectiveMetadata
        }
        let metadata = isSharedBook ? book.serverBook?.sharedMetadata : resolvedServerDetail?.metadata
        return metadata ?? DeviceBookMetadata(title: book.title, authors: effectiveAuthors)
    }

    private var membership: (shelfID: String?, categoryPath: [String]?, tags: [String]) {
        let actual = model.membership(for: book)
        return (
            actual.shelfID,
            previewCategoryPath ?? actual.categoryPath,
            previewTags ?? actual.tags
        )
    }

    private var seriesBadge: String? {
        guard let series = effectiveMetadata.series, !series.isEmpty else { return nil }
        if let idx = effectiveMetadata.seriesIndex {
            let num = Int(exactly: idx).map { String($0) } ?? String(idx)
            return "\(series) · #\(num)"
        }
        return series
    }

    private var formattedSize: String? {
        guard let size = book.size, size > 0 else { return nil }
        return ByteCountFormatter.string(fromByteCount: Int64(size), countStyle: .file)
    }

    private var statusTint: Color {
        switch book.readStatus ?? .idle {
        case .reading: return Color.blue.opacity(0.85)
        case .finished: return Color.green.opacity(0.85)
        case .wishlist: return Color.orange.opacity(0.85)
        case .abandoned: return Color.red.opacity(0.8)
        case .idle: return .secondary
        }
    }

    private func statusIcon(for status: ReaderReadStatus) -> String {
        switch status {
        case .wishlist: return "bookmark"
        case .idle: return "clock"
        case .reading: return "circle.lefthalf.filled"
        case .finished: return "checkmark.circle"
        case .abandoned: return "xmark.circle"
        }
    }

    private struct MetricItem: Identifiable {
        let id: String
        let label: String
        let primary: String
        let secondary: String?
        let systemImage: String?
        let action: (() -> Void)?

        init(
            id: String,
            label: String,
            primary: String,
            secondary: String? = nil,
            systemImage: String? = nil,
            action: (() -> Void)? = nil
        ) {
            self.id = id
            self.label = label
            self.primary = primary
            self.secondary = secondary
            self.systemImage = systemImage
            self.action = action
        }
    }

    private struct InfoRow: Identifiable {
        let id: String
        let label: String
        let value: String
        let copyable: Bool
    }

    private var highlightMetrics: [MetricItem] {
        var items: [MetricItem] = []
        let meta = effectiveMetadata

        if let path = membership.categoryPath, let leaf = path.last, !leaf.isEmpty {
            let parent = path.count > 1 ? path.dropLast().joined(separator: " / ") : nil
            items.append(MetricItem(
                id: "category",
                label: bookDockText("分类"),
                primary: leaf,
                secondary: parent,
                action: { filterLibraryByCategory(path) }
            ))
        }

        let wordCount = isSharedBook ? book.serverBook?.sharedWordCount : resolvedServerDetail?.wordCount
        if let words = wordCount ?? previewWordCount, words > 0 {
            let metric = wordCountMetric(words)
            items.append(MetricItem(
                id: "words",
                label: bookDockText("字数"),
                primary: metric.number,
                secondary: metric.unit
            ))
        }

        if let language = meta.language, !language.isEmpty {
            let code = languageMetricCode(language)
            items.append(MetricItem(
                id: "language",
                label: bookDockText("语言"),
                primary: code,
                secondary: formatLanguage(language)
            ))
        }

        if let published = meta.published, !published.isEmpty {
            let split = splitDateMetric(formatPublishedDate(published))
            items.append(MetricItem(
                id: "published",
                label: bookDockText("出版日期"),
                primary: split.primary,
                secondary: split.secondary
            ))
        }

        items.append(MetricItem(
            id: "format",
            label: bookDockText("格式"),
            primary: book.format.uppercased()
        ))

        if let size = formattedSize {
            let parts = size.split(separator: " ", maxSplits: 1).map(String.init)
            items.append(MetricItem(
                id: "size",
                label: bookDockText("大小"),
                primary: parts.first ?? size,
                secondary: parts.count > 1 ? parts[1] : nil
            ))
        }

        return items
    }

    private var secondaryInfoRows: [InfoRow] {
        var rows: [InfoRow] = []
        let meta = effectiveMetadata
        if let publisher = meta.publisher, !publisher.isEmpty {
            rows.append(InfoRow(id: "publisher", label: bookDockText("出版社"), value: publisher, copyable: false))
        }
        if let isbn = meta.isbn, !isbn.isEmpty {
            rows.append(InfoRow(id: "isbn", label: "ISBN", value: isbn, copyable: true))
        }
        if !isSharedBook, let source = resolvedServerDetail?.book.source ?? book.serverBook?.source {
            let unavailable = resolvedServerDetail?.book.sourceUnavailable ?? book.serverBook?.sourceUnavailable ?? false
            let libraryName = source.libraryName?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            let value = (!unavailable && !libraryName.isEmpty) ? libraryName : bookDockText("来源已不可用")
            rows.append(InfoRow(id: "sourceLibrary", label: bookDockText("来源书库"), value: value, copyable: false))
        }
        if let createdAt = book.createdAt {
            rows.append(InfoRow(id: "createdAt", label: bookDockText("添加时间"), value: formatISODate(createdAt), copyable: false))
        }
        if let fileName = book.deviceBook?.fileName, !fileName.isEmpty {
            rows.append(InfoRow(id: "fileName", label: bookDockText("原始文件"), value: fileName, copyable: true))
        }
        return rows
    }

    private var trimmedDescription: String? {
        let text = effectiveMetadata.description?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return text.isEmpty ? nil : text
    }

    private var hasMoreInfo: Bool {
        !secondaryInfoRows.isEmpty || (effectiveMetadata.subjects?.isEmpty == false)
    }

    private var hasTagChips: Bool {
        !membership.tags.isEmpty
    }

    var body: some View {
        attachAlerts(to: attachSheets(to: mainScrollContent))
    }

    private var isInitialDetailLoading: Bool {
        guard book.serverBook != nil, loadingDetail else { return false }
        return isSharedBook ? currentSharedWork == nil : resolvedServerDetail == nil
    }

    private var mainScrollContent: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                heroSection
                Group {
                    if let upload = model.activeUpload(for: book), upload.isVisible {
                        UploadDetailBanner(upload: upload) {
                            if let deviceBook = book.deviceBook {
                                model.cancelMigration(for: deviceBook.id)
                            }
                        }
                        .padding(.horizontal, 16)
                        .padding(.top, 14)
                    }
                }
                .animation(reduceMotion ? nil : .snappy(duration: 0.28), value: model.activeUpload(for: book)?.isVisible == true)
                if let work = currentSharedWork, work.readableVersions.count > 1 {
                    versionPicker(work)
                        .frame(maxWidth: .infinity)
                        .padding(.top, 12)
                }
                if isSharedBook && sharedLoadingFailed {
                    Button(bookDockText("重新加载版本")) { Task { await loadServerDetailIfNeeded(force: true) } }
                        .font(.footnote)
                        .frame(maxWidth: .infinity)
                        .padding(.top, 12)
                } else if !isSharedBook && privateLoadingFailed {
                    Button(bookDockText("重试")) { Task { await loadServerDetailIfNeeded(force: true) } }
                        .font(.footnote)
                        .frame(maxWidth: .infinity)
                        .padding(.top, 12)
                }

                VStack(alignment: .leading, spacing: 26) {
                    if trimmedDescription != nil || hasTagChips {
                        contentOverviewSection
                    } else if isInitialDetailLoading {
                        DelayedLoadingView(active: true) {
                            detailDescriptionPlaceholder
                        }
                    }

                    if !highlightMetrics.isEmpty {
                        metricsStripSection
                    } else if isInitialDetailLoading {
                        DelayedLoadingView(active: true) {
                            detailMetricsPlaceholder
                        }
                    }

                    if hasMoreInfo {
                        moreInfoSection
                    }

                    let scope = reviewScope
                    BookReviewSectionView(
                        book: book,
                        model: model,
                        server: model.server,
                        hideWhenEmpty: true,
                        composeRequestID: reviewComposeRequestID,
                        onMenuStateChange: { state in
                            scopedReviewMenuState = (scope, state)
                        }
                    )
                    .id(scope)
                }
                .padding(.horizontal, 20)
                .padding(.top, 24)
                .padding(.bottom, 40)
            }
            .frame(maxWidth: 780, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .background {
            ZStack(alignment: .top) {
                Color(.systemBackground)
                LinearGradient(
                    stops: [
                        .init(color: ambientTint.opacity(colorScheme == .dark ? 0.62 : 0.72), location: 0),
                        .init(color: ambientTint.opacity(colorScheme == .dark ? 0.24 : 0.26), location: 0.48),
                        .init(color: Color(.systemBackground).opacity(0), location: 1)
                    ],
                    startPoint: .top,
                    endPoint: .bottom
                )
                .frame(height: 460)
                .animation(.easeOut(duration: 0.3), value: coverAccentKey)
            }
            .ignoresSafeArea()
        }
        .toolbar(.hidden, for: .tabBar)
        .toolbarBackground(showNavTitle ? .automatic : .hidden, for: .navigationBar)
        .coordinateSpace(name: "bookDetailScroll")
        .onPreferenceChange(HeroTitleMinYKey.self) { minY in
            let shouldShow = minY < -12
            if shouldShow != showNavTitle {
                withAnimation(.easeInOut(duration: 0.18)) {
                    showNavTitle = shouldShow
                }
            }
        }
        .navigationTitle(showNavTitle ? book.title : "")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                if hasToolbarMenu {
                    toolbarMenu
                }
            }
        }
        .tint(.primary)
        .task(id: [initialBook.id, initialBook.serverBook?.sharedLibraryId, initialBook.serverBook?.sharedLibraryBookId,
                   initialBook.serverBook?.sharedVersionLinkId, model.server?.account?.id, model.server?.account?.instance.absoluteString]) {
            if sharedWorkAccount != model.server?.account {
                sharedWork = nil
                selectedVersionID = nil
                collectedVersionIDs = []
            }
            await loadServerDetailIfNeeded(force: !isSharedBook)
        }
        .onChange(of: selectedVersion?.id) { _, _ in
            descriptionExpanded = false
            descriptionTruncated = false
            moreInfoExpanded = false
        }
        .onChange(of: trimmedDescription) { _, _ in
            descriptionTruncated = false
        }
        .task(id: [book.id, book.serverBook?.revisionId], priority: .utility) {
            if let server = model.server, let store = model.remoteStore, let serverBook = book.serverBook {
                await store.prefetchOpening(serverBook, from: server)
            }
        }
    }

    @ViewBuilder
    private func attachSheets<Content: View>(to content: Content) -> some View {
        content
        .navigationDestination(isPresented: $showArchive) {
            BookArchiveView(
                model: model,
                entry: model.archiveEntryOrPlaceholder(for: book),
                allowOpenDetail: false
            )
        }
        .sheet(isPresented: $showEditSheet) {
            BookMetadataEditSheet(
                model: model,
                book: book,
                initialAuthors: effectiveAuthors,
                initialMetadata: effectiveMetadata,
                initialCategoryPath: membership.categoryPath,
                initialTags: membership.tags,
                rawBookmeta: resolvedServerDetail?.rawBookmeta ?? [:],
                isCollectedShared: resolvedServerDetail?.isCollectedShared ?? false,
                descriptionOverridden: resolvedServerDetail?.descriptionOverridden ?? false,
                sharedEdit: sharedEdit,
                onSharedSaved: { result in
                    guard let context = sharedEdit else { return }
                    applySharedSave(result, libraryID: context.libraryID, connection: context.connection, account: context.account)
                }
            ) { undoReceipt in
                if let undoReceipt, let connection = model.server, let account = connection.account {
                    registerPrivateUndo(undoReceipt, connection: connection, account: account)
                }
                Task { await loadServerDetailIfNeeded(force: true) }
            }
        }
        .sheet(item: $downloadTarget) { target in
            BookDownloadSheet(model: model, books: [target])
        }
        .sheet(isPresented: $showTocRebuildSheet) {
            BookTocRebuildSheet(model: model, book: book) {
                Task { await loadServerDetailIfNeeded(force: true) }
            }
        }
        .sheet(item: $shareContext) { context in
            BookShareSheet(model: model, context: context)
        }
    }

    @ViewBuilder
    private func attachAlerts<Content: View>(to content: Content) -> some View {
        content
        .alert(bookDockText("新建书架"), isPresented: $showCreateShelfAlert) {
            TextField(bookDockText("书架名称"), text: $newShelfName)
            Button(bookDockText("创建")) {
                let name = newShelfName.trimmingCharacters(in: .whitespacesAndNewlines)
                guard !name.isEmpty else { return }
                Task {
                    do {
                        let created = try await model.createShelf(name: name, forceDevice: !model.isConnected)
                        try await model.updateBookOrganization(for: book, shelfID: .set(created.id))
                        await loadServerDetailIfNeeded(force: true)
                    } catch {
                        model.showError(error)
                    }
                }
            }
            Button(bookDockText("取消"), role: .cancel) {}
        }
        .alert(
            bookDockText("上传《\(book.title)》到服务器？"),
            isPresented: $confirmingMigrate
        ) {
            Button(bookDockText("上传")) {
                migrateBookToServer()
            }
            Button(bookDockText("取消"), role: .cancel) {}
        } message: {
            Text(bookDockText("将文件、元数据、阅读进度、笔记、书评和阅读记录上传到服务器私人书库，成功后删除本机副本。"))
        }
        .alert(
            bookDockText("服务器已有《\(book.title)》"),
            isPresented: $confirmingDuplicateCleanup
        ) {
            Button(bookDockText("删除本机副本"), role: .destructive) {
                purgeDuplicateLocalBook()
            }
            Button(bookDockText("取消"), role: .cancel) {}
        } message: {
            Text(bookDockText("删除本机重复文件，保留本机阅读档案。"))
        }
        .removeBooksConfirmationDialog(
            title: book.serverBook?.kind == "shared"
                ? bookDockText("彻底删除《\(book.title)》？")
                : bookDockText("将《\(book.title)》移至回收站？"),
            isPresented: $confirmingDelete,
            includesPermanentDeletion: book.serverBook?.kind == "shared"
        ) { deleteReadingData in
            Task {
                do {
                    try await model.moveToTrash(book, deleteReadingData: deleteReadingData, undoManager: undoManager)
                    dismiss()
                } catch {
                    model.showError(error)
                }
            }
        }
        .alert(sharedActionTitle,
               isPresented: Binding(get: { pendingSharedAction != nil }, set: { if !$0 { pendingSharedAction = nil } }),
               presenting: pendingSharedAction) { action in
            Button(sharedActionLabel(action), role: .destructive) { performSharedAction(action) }
            Button(bookDockText("取消"), role: .cancel) {}
        } message: { action in
            Text(sharedActionMessage(action))
        }
    }

    private var toolbarMenu: some View {
        Menu {
            if canShareBook {
                Button {
                    shareContext = shareContextForBook()
                } label: {
                    Label(bookDockText("分享"), systemImage: "square.and.arrow.up")
                }
                .disabled(loadingDetail)
            }
            if reviewMenuState.canCompose {
                Button {
                    reviewComposeRequestID += 1
                } label: {
                    Label(
                        bookDockText(reviewMenuState.hasOwnReview ? "编辑书评" : "写书评"),
                        systemImage: reviewMenuState.hasOwnReview ? "star.fill" : "star"
                    )
                }
            }
            if canShareBook || reviewMenuState.canCompose {
                Divider()
            }
            toolbarEditItems
            toolbarTransferItems
            if isSharedBook {
                sharedManagementItems
            } else {
                toolbarDeleteItem
            }
        } label: {
            Image(systemName: "ellipsis")
        }
        .accessibilityLabel(bookDockText("更多操作"))
    }

    private var canShareBook: Bool {
        shareContextForBook() != nil
    }

    private func versionLabel(_ version: BookDockServer.CatalogPage.Version,
                              in work: BookDockServer.CatalogPage.Work) -> String {
        if let name = version.name, !name.isEmpty { return name }
        let ordered = work.versions.sorted { ($0.createdAt ?? 0, $0.id) < ($1.createdAt ?? 0, $1.id) }
        let number = (ordered.firstIndex { $0.id == version.id } ?? 0) + 1
        return bookDockText("版本 \(number)")
    }

    private func versionPicker(_ work: BookDockServer.CatalogPage.Work) -> some View {
        Picker(bookDockText("版本"), selection: Binding(
            get: { selectedVersion?.id ?? "" },
            set: { selectedVersionID = $0 }
        )) {
            ForEach(work.readableVersions) { version in
                let label = versionLabel(version, in: work)
                Text(version.id == work.defaultVersionLinkId ? "\(label) · \(bookDockText("默认版本"))" : label)
                    .tag(version.id)
            }
        }
        .pickerStyle(.menu)
        .disabled(loadingDetail || sharedMutation)
    }

    @ViewBuilder
    private var sharedManagementItems: some View {
        if let work = currentSharedWork, let version = selectedVersion {
            if canManageSharedWork {
                Divider()
                Button {
                    updateSharedVisibility(work: ["pinned": work.pinnedAt == nil])
                } label: {
                    Label(bookDockText(work.pinnedAt == nil ? "置顶" : "取消置顶"),
                          systemImage: work.pinnedAt == nil ? "pin" : "pin.slash")
                }
                .disabled(sharedMutation)
                if work.effectiveHidden == true && work.hidden != true {
                    Label(bookDockText(work.hiddenReason == "tag" ? "标签已隐藏" : "分类已隐藏"), systemImage: "eye.slash")
                } else {
                    let hidden = work.hidden == true || (work.versions.count == 1 && version.status == "unlisted")
                    Button {
                        if hidden && work.versions.count == 1 && version.status == "unlisted" {
                            updateSharedVisibility(work: ["hidden": false], version: version, status: "published")
                        } else {
                            updateSharedVisibility(work: ["hidden": !hidden])
                        }
                    } label: {
                        Label(bookDockText(hidden ? "显示作品" : "隐藏作品"), systemImage: hidden ? "eye" : "eye.slash")
                    }
                    .disabled(sharedMutation)
                }
                if work.versions.count > 1 {
                    Button {
                        if version.status != "unlisted", !work.versions.contains(where: {
                            $0.id != version.id && $0.status == "published"
                        }) {
                            pendingSharedAction = .hideLastVersion(version)
                        } else {
                            updateSharedVisibility(version: version, status: version.status == "unlisted" ? "published" : "unlisted")
                        }
                    } label: {
                        Label(bookDockText(version.status == "unlisted" ? "显示此版本" : "隐藏此版本"),
                              systemImage: version.status == "unlisted" ? "eye" : "eye.slash")
                    }
                    .disabled(sharedMutation)
                }
            }
            if canManageSharedWork || version.maintainable == true {
                Divider()
                if work.versions.count > 1 || !canManageSharedWork {
                    Button(role: .destructive) {
                        pendingSharedAction = .deleteVersion(version)
                    } label: {
                        Label(bookDockText("删除此版本"), systemImage: "trash")
                    }
                    .disabled(sharedMutation)
                }
                if canManageSharedWork {
                    Button(role: .destructive) {
                        pendingSharedAction = .deleteWork
                    } label: {
                        Label(bookDockText("删除作品"), systemImage: "trash")
                    }
                    .disabled(sharedMutation)
                }
            }
        }
    }

    private var sharedActionTitle: String {
        guard let pendingSharedAction else { return "" }
        switch pendingSharedAction {
        case .deleteWork: return bookDockText("删除作品《\(currentSharedWork?.title ?? book.title)》？")
        case .deleteVersion(let version), .hideLastVersion(let version):
            guard let work = currentSharedWork else { return sharedActionLabel(pendingSharedAction) }
            let label = versionLabel(version, in: work)
            if case .hideLastVersion = pendingSharedAction { return bookDockText("隐藏「\(label)」？") }
            return bookDockText("删除「\(label)」？")
        }
    }

    private func sharedActionLabel(_ action: SharedAction) -> String {
        switch action {
        case .deleteWork: bookDockText("删除作品")
        case .deleteVersion: bookDockText("删除此版本")
        case .hideLastVersion: bookDockText("隐藏此版本")
        }
    }

    private func sharedActionMessage(_ action: SharedAction) -> String {
        switch action {
        case .deleteWork: bookDockText("作品及其所有版本将从此共享书库移除。")
        case .deleteVersion:
            currentSharedWork?.versions.count == 1
                ? bookDockText("如果这是最后一个版本，作品也会从共享书库移除。")
                : bookDockText("此版本将从共享书库移除，其他版本会保留。")
        case .hideLastVersion: bookDockText("这是最后一个可见版本，普通成员将无法从共享书库访问该作品。")
        }
    }

    @ViewBuilder
    private var toolbarEditItems: some View {
        if isEditable {
            Button {
                if isSharedBook {
                    Task { await openSharedEditor() }
                } else if book.isDevice || resolvedServerDetail != nil {
                    showEditSheet = true
                } else {
                    Task {
                        do {
                            try await loadServerDetail()
                            showEditSheet = true
                        } catch {
                            model.showError(error)
                        }
                    }
                }
            } label: {
                Label(bookDockText("编辑信息"), systemImage: "pencil")
            }
            .disabled(loadingDetail || sharedMutation)

            if !isSharedBook {
                BookShelfMenu(model: model, book: book, onRequestCreateShelf: {
                    newShelfName = ""
                    showCreateShelfAlert = true
                }) {
                    Task { await loadServerDetailIfNeeded(force: true) }
                }
            }

            if !isSharedBook && book.format.lowercased() == "txt" {
                Button {
                    showTocRebuildSheet = true
                } label: {
                    Label(bookDockText("重新分章"), systemImage: "list.bullet.indent")
                }
            }
        }
    }

    @ViewBuilder
    private var toolbarTransferItems: some View {
        let hasOfflineToggle = book.serverBook != nil && canReadSelectedVersion
        let hasTransferActions = hasOfflineToggle
            || (book.isDevice && model.isConnected && model.allowsServerUpload)
            || book.isDevice
            || (book.serverBook?.readable == true && model.isConnected && canReadSelectedVersion)

        if hasTransferActions && isEditable {
            Divider()
        }

        if let serverBook = book.serverBook, canReadSelectedVersion {
            Button {
                if book.isDownloaded {
                    model.removeDownload(serverBook)
                } else {
                    model.downloadBook(serverBook)
                }
            } label: {
                Label(
                    bookDockText(book.isDownloaded ? "移除离线缓存" : "离线缓存"),
                    systemImage: book.isDownloaded ? "icloud.slash" : "icloud.and.arrow.down"
                )
            }
        }

        if book.isDevice && model.isConnected && model.allowsServerUpload {
            Button {
                confirmingMigrate = true
            } label: {
                Label(
                    bookDockText(model.isMigrating(book) ? "上传中…" : "上传到服务器"),
                    systemImage: "icloud.and.arrow.up"
                )
            }
            .disabled(model.isMigrating(book))
        }

        if book.isDevice || (book.serverBook?.readable == true && model.isConnected && canReadSelectedVersion) {
            Button {
                let label = currentSharedWork.flatMap { work in
                    selectedVersion.map { versionLabel($0, in: work) }
                }
                downloadTarget = BookExportTarget(item: book, version: selectedVersion, versionLabel: label)
            } label: {
                Label(bookDockText("下载"), systemImage: "arrow.down.to.line")
            }
        }
    }

    @ViewBuilder
    private var toolbarDeleteItem: some View {
        if isEditable {
            Divider()

            Button(role: .destructive) {
                confirmingDelete = true
            } label: {
                Label(bookDockText("删除"), systemImage: "trash")
            }
        }
    }

    private var heroSection: some View {
        let shadowTint = (coverAccentUIColor != nil && coverAccentKey == coverAccentCacheKey)
            ? ambientTint
            : .black
        return VStack(spacing: 0) {
            BookCoverView(
                book: book,
                server: model.server,
                displayMode: .fullBottom,
                onResolvedImage: { image in
                    let key = coverAccentCacheKey
                    guard let image else {
                        if coverAccentKey == key {
                            coverAccentUIColor = nil
                        }
                        return
                    }
                    if let cached = CoverDominantColorExtractor.shared.cachedColor(for: key) {
                        coverAccentUIColor = cached
                        coverAccentKey = key
                        return
                    }
                    Task {
                        let extracted = await CoverDominantColorExtractor.shared.extract(from: image, cacheKey: key)
                        guard !Task.isCancelled, coverAccentCacheKey == key else { return }
                        coverAccentUIColor = extracted
                        coverAccentKey = key
                    }
                }
            )
            .frame(width: 184)
            .shadow(color: shadowTint.opacity(colorScheme == .dark ? 0.50 : 0.28), radius: 28, y: 16)
            .shadow(color: .black.opacity(colorScheme == .dark ? 0.35 : 0.10), radius: 6, y: 3)
            .readerTransitionSource(id: "detail-\(book.id)", in: readerTransitionNamespace)
            .padding(.top, 8)

            VStack(spacing: 5) {
                if let seriesBadge, let series = effectiveMetadata.series, !series.isEmpty {
                    Button {
                        filterLibraryBySeries(series)
                    } label: {
                        HStack(spacing: 3) {
                            Text(seriesBadge)
                            Image(systemName: "chevron.right")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(.tertiary)
                        }
                        .font(.caption.weight(.medium))
                        .tracking(0.3)
                        .foregroundStyle(.secondary)
                        .padding(.bottom, 2)
                    }
                    .buttonStyle(.plain)
                }

                Text(book.title)
                    .font(.system(size: 25, weight: .bold))
                    .foregroundStyle(.primary)
                    .multilineTextAlignment(.center)
                    .lineLimit(3)
                    .fixedSize(horizontal: false, vertical: true)
                    .background(
                        GeometryReader { proxy in
                            Color.clear.preference(
                                key: HeroTitleMinYKey.self,
                                value: proxy.frame(in: .named("bookDetailScroll")).minY
                            )
                        }
                    )

                if !effectiveAuthors.isEmpty {
                    Button {
                        filterLibraryByAuthor(effectiveAuthors[0])
                    } label: {
                        HStack(spacing: 3) {
                            Text(effectiveAuthors.joined(separator: "、"))
                            Image(systemName: "chevron.right")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(.tertiary)
                        }
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    }
                    .buttonStyle(.plain)
                    .padding(.top, 1)
                }
            }
            .padding(.top, 20)
            .padding(.horizontal, 28)

            heroActionRow
                .padding(.top, 20)
                .padding(.horizontal, 20)
                .padding(.bottom, 6)
        }
        .frame(maxWidth: .infinity)
    }

    private var heroActionRow: some View {
        let btnColors = primaryButtonColors
        let showsArchiveButton = !isSharedBook || alreadyCollected
        return VStack(spacing: 10) {
            Button {
                model.openBook(book, transitionSourceID: "detail-\(book.id)")
            } label: {
                HStack(spacing: 8) {
                    Image(systemName: "book.fill")
                        .font(.subheadline.weight(.semibold))
                    if let progressText = book.progressDisplayText {
                        Text(bookDockText("继续阅读"))
                        Text("·")
                            .opacity(0.55)
                        Text(progressText)
                            .monospacedDigit()
                    } else if book.hasStartedReading {
                        Text(bookDockText("继续阅读"))
                    } else {
                        Text(bookDockText("开始阅读"))
                    }
                }
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(btnColors.foreground)
                .frame(maxWidth: .infinity)
                .frame(height: 50)
                .background(btnColors.background, in: Capsule())
                .contentShape(Capsule())
            }
            .buttonStyle(DetailPressButtonStyle())
            .disabled(!canReadSelectedVersion)

            HStack(spacing: 10) {
                if isEditable && !isSharedBook {
                    readStatusMenu
                        .frame(maxWidth: .infinity)
                } else if isSharedBook, let serverBook = book.serverBook {
                    Button {
                        collectBook(serverBook)
                    } label: {
                        HStack(spacing: 6) {
                            if collecting {
                                ProgressView()
                                    .controlSize(.small)
                            } else {
                                Image(systemName: alreadyCollected ? "checkmark" : "plus")
                                    .font(.caption.weight(.semibold))
                            }
                            Text(alreadyCollected ? bookDockText("已加入") : bookDockText("加入书库"))
                                .font(.subheadline.weight(.semibold))
                        }
                        .foregroundStyle(alreadyCollected ? .secondary : .primary)
                        .frame(maxWidth: .infinity)
                        .frame(height: 44)
                        .background(
                            Capsule()
                                .fill(colorScheme == .dark ? Color.white.opacity(0.06) : Color(.systemBackground).opacity(0.68))
                        )
                        .overlay(
                            Capsule()
                                .strokeBorder(Color.primary.opacity(alreadyCollected ? 0.10 : 0.18), lineWidth: 1)
                        )
                        .contentShape(Capsule())
                    }
                    .buttonStyle(DetailPressButtonStyle())
                    .disabled(alreadyCollected || collecting || serverBook.sharedVersionLinkId == nil || !canReadSelectedVersion)
                }

                if showsArchiveButton {
                    Button {
                        showArchive = true
                    } label: {
                        HStack(spacing: 6) {
                            Image(systemName: "book.pages")
                                .font(.subheadline.weight(.medium))
                            Text(bookDockText("阅读档案"))
                                .font(.subheadline.weight(.semibold))
                        }
                        .foregroundStyle(.primary)
                        .frame(maxWidth: .infinity)
                        .frame(height: 44)
                        .background(
                            Capsule()
                                .fill(colorScheme == .dark ? Color.white.opacity(0.06) : Color(.systemBackground).opacity(0.68))
                        )
                        .overlay(
                            Capsule()
                                .strokeBorder(Color.primary.opacity(0.18), lineWidth: 1)
                        )
                        .contentShape(Capsule())
                    }
                    .buttonStyle(DetailPressButtonStyle())
                }
            }
        }
    }

    private var readStatusMenu: some View {
        Menu {
            ForEach(ReaderReadStatus.allCases, id: \.self) { status in
                Button {
                    updateStatus(status)
                } label: {
                    Label(status.label, systemImage: book.readStatus == status ? "checkmark" : statusIcon(for: status))
                }
            }
        } label: {
            HStack(spacing: 6) {
                Image(systemName: statusIcon(for: book.readStatus ?? .idle))
                    .font(.subheadline.weight(.medium))
                Text(book.readStatus?.label ?? ReaderReadStatus.idle.label)
                    .font(.subheadline.weight(.semibold))
                    .lineLimit(1)
                Image(systemName: "chevron.down")
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(.secondary)
            }
            .foregroundStyle(.primary)
            .frame(maxWidth: .infinity)
            .frame(height: 44)
            .background(
                Capsule()
                    .fill(colorScheme == .dark ? Color.white.opacity(0.06) : Color(.systemBackground).opacity(0.68))
            )
            .overlay(
                Capsule()
                    .strokeBorder(Color.primary.opacity(0.18), lineWidth: 1)
            )
            .contentShape(Capsule())
        }
        .disabled(updatingStatus)
    }

    private var contentOverviewSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            if let text = trimmedDescription {
                ExpandableDescriptionBlock(
                    text: text,
                    expanded: $descriptionExpanded,
                    isTruncated: $descriptionTruncated
                )
            }

            if hasTagChips {
                DetailFlowLayout(spacing: 8, alignment: .leading) {
                    ForEach(membership.tags, id: \.self) { tag in
                        Button {
                            filterLibraryByTag(tag)
                        } label: {
                            HStack(spacing: 2) {
                                Text("#")
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(.tertiary)
                                Text(tag)
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(.secondary)
                            }
                            .padding(.horizontal, 10)
                            .padding(.vertical, 6)
                            .background(Color(.secondarySystemFill).opacity(0.8), in: Capsule())
                            .contentShape(Capsule())
                        }
                        .buttonStyle(DetailPressButtonStyle())
                    }
                }
            }
        }
    }

    @ViewBuilder
    private var metricsStripSection: some View {
        VStack(spacing: 0) {
            Divider()
            Group {
                if highlightMetrics.count <= 3 {
                    HStack(alignment: .center, spacing: 0) {
                        ForEach(Array(highlightMetrics.enumerated()), id: \.element.id) { index, item in
                            if index > 0 {
                                Rectangle()
                                    .fill(Color(.separator).opacity(0.45))
                                    .frame(width: 0.5, height: 42)
                            }
                            metricColumn(item)
                                .frame(maxWidth: .infinity)
                        }
                    }
                } else {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(alignment: .center, spacing: 0) {
                            ForEach(Array(highlightMetrics.enumerated()), id: \.element.id) { index, item in
                                if index > 0 {
                                    Rectangle()
                                        .fill(Color(.separator).opacity(0.45))
                                        .frame(width: 0.5, height: 42)
                                }
                                metricColumn(item)
                                    .frame(minWidth: 86)
                                    .padding(.horizontal, 8)
                            }
                        }
                    }
                    .padding(.horizontal, -20)
                    .contentMargins(.horizontal, 16, for: .scrollContent)
                }
            }
            .padding(.vertical, 16)
            Divider()
        }
    }

    @ViewBuilder
    private func metricColumn(_ item: MetricItem) -> some View {
        let content = VStack(spacing: 4) {
            Text(item.label)
                .font(.caption2.weight(.medium))
                .foregroundStyle(.secondary)
            Text(item.primary)
                .font(.system(size: item.id == "category" ? 17 : 19, weight: .bold, design: item.id == "category" ? .default : .rounded))
                .foregroundStyle(.primary)
                .monospacedDigit()
                .lineLimit(1)
                .frame(minHeight: 24)
            if let secondary = item.secondary {
                Text(secondary)
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            } else {
                Text(" ")
                    .font(.caption2)
                    .hidden()
            }
        }
        if let action = item.action {
            Button(action: action) {
                content
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        } else {
            content
        }
    }

    private var moreInfoSection: some View {
        let subjects = effectiveMetadata.subjects ?? []
        let totalCount = secondaryInfoRows.count + (subjects.isEmpty ? 0 : 1)
        let shouldFold = totalCount > 4
        let visibleRows = (shouldFold && !moreInfoExpanded) ? Array(secondaryInfoRows.prefix(3)) : secondaryInfoRows
        let showSubjects = !subjects.isEmpty && (!shouldFold || moreInfoExpanded)

        return VStack(alignment: .leading, spacing: 12) {
            ForEach(visibleRows) { row in
                infoRowView(row)
            }

            if showSubjects {
                VStack(alignment: .leading, spacing: 6) {
                    Text(bookDockText("书籍主题"))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    DetailFlowLayout(spacing: 6, alignment: .leading) {
                        ForEach(subjects, id: \.self) { subject in
                            Text(subject)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .padding(.horizontal, 9)
                                .padding(.vertical, 4)
                                .background(Color(.secondarySystemFill), in: Capsule())
                        }
                    }
                }
                .padding(.top, 2)
            }

            if shouldFold {
                Button {
                    withAnimation(.easeInOut(duration: 0.2)) {
                        moreInfoExpanded.toggle()
                    }
                } label: {
                    HStack(spacing: 4) {
                        Text(moreInfoExpanded ? bookDockText("收起") : bookDockText("展开更多信息"))
                        Image(systemName: moreInfoExpanded ? "chevron.up" : "chevron.down")
                            .font(.caption2.weight(.semibold))
                    }
                    .font(.footnote.weight(.medium))
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity)
                    .padding(.top, 4)
                }
                .buttonStyle(.plain)
            }
        }
    }

    @ViewBuilder
    private func infoRowView(_ row: InfoRow) -> some View {
        if row.copyable {
            Button {
                UIPasteboard.general.string = row.value
                model.showToast(.info, bookDockText("已复制"))
            } label: {
                HStack(alignment: .top, spacing: 12) {
                    Text(row.label)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    Spacer(minLength: 12)
                    HStack(spacing: 5) {
                        Text(row.value)
                            .font(.subheadline)
                            .foregroundStyle(.primary)
                            .multilineTextAlignment(.trailing)
                        Image(systemName: "doc.on.doc")
                            .font(.caption2)
                            .foregroundStyle(.tertiary)
                    }
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        } else {
            HStack(alignment: .top, spacing: 12) {
                Text(row.label)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                Spacer(minLength: 12)
                Text(row.value)
                    .font(.subheadline)
                    .foregroundStyle(.primary)
                    .multilineTextAlignment(.trailing)
            }
        }
    }

    private func filterLibraryByAuthor(_ author: String) {
        model.authorFilter = author
        model.applyFilters()
        dismiss()
    }

    private func filterLibraryBySeries(_ series: String) {
        model.seriesFilter = series
        model.applyFilters()
        dismiss()
    }

    private func migrateBookToServer() {
        guard let deviceBook = book.deviceBook, !model.isMigrating(book) else { return }
        Task {
            do {
                let result = try await model.migrateDeviceBook(deviceBook.id, removeDeviceCopy: true)
                if result.removedDeviceCopy {
                    model.showToast(.success, bookDockText("已上传到服务器"))
                    dismiss()
                } else {
                    model.showToast(.info, bookDockText("已上传至服务器，本机副本已保留"))
                }
            } catch is CancellationError {
            } catch let error as URLError where error.code == .cancelled {
            } catch let error as ServerError where error.code == "BOOK_DUPLICATE" {
                confirmingDuplicateCleanup = true
            } catch {
                model.showError(error)
            }
        }
    }

    private func purgeDuplicateLocalBook() {
        guard let deviceBook = book.deviceBook else { return }
        Task {
            do {
                try await model.purgeDuplicateDeviceBook(deviceBook.id)
                model.showToast(.success, bookDockText("已删除本机副本"))
                dismiss()
            } catch {
                model.showError(error)
            }
        }
    }

    private func filterLibraryByCategory(_ path: [String]) {
        if let matched = model.directoryCategories.first(where: { $0.path == path }) {
            model.selectedCategory = matched
        } else {
            model.selectedCategory = ServerCategory(
                id: "path:" + path.joined(separator: "/"),
                path: path,
                name: path.last ?? "",
                parentId: nil
            )
        }
        model.applyFilters()
        dismiss()
    }

    private func filterLibraryByTag(_ tag: String) {
        if let matched = model.directoryTags.first(where: { $0.name == tag }) {
            model.selectedTag = matched
        } else {
            model.selectedTag = ServerTag(id: "tag:" + tag, name: tag)
        }
        model.applyFilters()
        dismiss()
    }

    private var detailDescriptionPlaceholder: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(bookDockText("简介"))
                .font(.headline)
                .foregroundStyle(.primary)
            Text("这是一段用于书籍详情初次加载的简介占位文案，用来保持页面排版稳定，避免书评区在数据返回时发生突兀跳动。")
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .lineSpacing(5)
                .lineLimit(3)
        }
        .skeletonPlaceholder()
    }

    private var detailMetricsPlaceholder: some View {
        HStack(alignment: .center, spacing: 0) {
            ForEach(0..<3, id: \.self) { index in
                if index > 0 {
                    Rectangle()
                        .fill(Color(.separator).opacity(0.6))
                        .frame(width: 0.5, height: 34)
                }
                VStack(spacing: 5) {
                    Text("指标")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                    Text("12.4 万")
                        .font(.subheadline.weight(.semibold))
                }
                .frame(maxWidth: .infinity)
            }
        }
        .padding(.vertical, 2)
        .skeletonPlaceholder()
    }

    private func loadServerDetailIfNeeded(force: Bool = false) async {
        if isSharedBook {
            guard let initial = initialBook.serverBook, let libraryID = initial.sharedLibraryId,
                  let workID = initial.sharedLibraryBookId, let server = model.server, let account = server.account else { return }
            sharedLoadingFailed = false
            loadingDetail = true
            defer { loadingDetail = false }
            do {
                let work = try await server.cachedSharedWork(libraryID: libraryID, workID: workID, force: force)
                guard !Task.isCancelled, model.server === server, server.account == account else { return }
                sharedWork = work
                sharedWorkAccount = account
            } catch {
                guard !Task.isCancelled, model.server === server, server.account == account else { return }
                if (error as? ServerError)?.deniesAccess == true || (error as? ServerError)?.httpStatus == 404 {
                    sharedWork = nil
                }
                sharedLoadingFailed = true
            }
        } else {
            guard book.serverBook != nil, model.server != nil else { return }
            privateLoadingFailed = false
            do {
                try await loadServerDetail(force: force)
            } catch {
                guard !Task.isCancelled, !BookDockServer.isCancellation(error) else { return }
                if (error as? ServerError)?.deniesAccess == true || (error as? ServerError)?.httpStatus == 404 {
                    serverDetail = nil
                }
                privateLoadingFailed = true
            }
        }
    }

    private func openSharedEditor() async {
        guard canManageSharedWork, let work = currentSharedWork, let version = selectedVersion,
              let libraryID = initialBook.serverBook?.sharedLibraryId, let connection = model.server,
              let account = connection.account, !loadingDetail else { return }
        loadingDetail = true
        defer { loadingDetail = false }
        do {
            async let categories = connection.categories(in: libraryID, showHidden: true)
            async let tags = connection.tags(in: libraryID, showHidden: true)
            let taxonomy = try await (categories, tags)
            guard model.server === connection, connection.account == account, selectedVersion?.id == version.id else { return }
            sharedEdit = SharedBookEditContext(connection: connection, account: account, libraryID: libraryID, work: work,
                                               version: version, categories: taxonomy.0, tags: taxonomy.1)
            showEditSheet = true
        } catch {
            guard model.server === connection, connection.account == account else { return }
            model.showError(error)
        }
    }

    private func updateSharedVisibility(work patch: [String: Any] = [:],
                                        version: BookDockServer.CatalogPage.Version? = nil, status: String? = nil) {
        guard canManageSharedWork, let work = currentSharedWork, let libraryID = initialBook.serverBook?.sharedLibraryId,
              let connection = model.server, let account = connection.account, !sharedMutation else { return }
        sharedMutation = true
        Task {
            defer { sharedMutation = false }
            do {
                let fields: [String: Any] = status.map { ["status": $0] } ?? [:]
                let result = try await connection.saveSharedWork(libraryID: libraryID, workID: work.id, work: patch,
                                                                  versionID: version?.id, version: fields)
                applySharedSave(result, libraryID: libraryID, connection: connection, account: account)
            } catch {
                guard model.server === connection, connection.account == account else { return }
                model.showError(error)
            }
        }
    }

    private func applySharedSave(_ result: CatalogReceipt<BookDockServer.CatalogPage.Work>, libraryID: String,
                                 connection: BookDockServer, account: ServerAccount) {
        guard model.server === connection, connection.account == account else { return }
        sharedWork = result.data
        sharedWorkAccount = account
        connection.storeSharedWorkCache(result.data, libraryID: libraryID)
        registerSharedUndo(result.undo, connection: connection, account: account, libraryID: libraryID)
        Task { await model.refreshSharedLibraryBooks(libraryID, using: connection) }
    }

    private func performSharedAction(_ action: SharedAction) {
        if case .hideLastVersion(let version) = action {
            updateSharedVisibility(version: version, status: "unlisted")
            return
        }
        guard let work = currentSharedWork, let libraryID = initialBook.serverBook?.sharedLibraryId,
              let connection = model.server, let account = connection.account, !sharedMutation else { return }
        let versionID: String?
        switch action {
        case .deleteWork:
            guard canManageSharedWork else { return }
            versionID = nil
        case .deleteVersion(let version):
            guard canManageSharedWork || version.maintainable == true else { return }
            versionID = version.id
        case .hideLastVersion: return
        }
        sharedMutation = true
        Task {
            defer { sharedMutation = false }
            do {
                let response = try await connection.deleteSharedBook(libraryID: libraryID, workID: work.id, versionID: versionID)
                guard model.server === connection, connection.account == account else { return }
                registerSharedUndo(response.undo, connection: connection, account: account, libraryID: libraryID)
                if versionID == nil || response.data.trashed == true || response.data.workDeleted == true {
                    connection.invalidateSharedWorkCache(libraryID: libraryID, workID: work.id, discard: true)
                    dismiss()
                } else if let remaining = try? await connection.sharedWork(libraryID: libraryID, workID: work.id),
                          model.server === connection, connection.account == account, !remaining.readableVersions.isEmpty {
                    sharedWork = remaining
                    connection.storeSharedWorkCache(remaining, libraryID: libraryID)
                    if let id = selectedVersionID, !remaining.readableVersions.contains(where: { $0.id == id }) {
                        selectedVersionID = nil
                    }
                } else {
                    connection.invalidateSharedWorkCache(libraryID: libraryID, workID: work.id, discard: true)
                    dismiss()
                }
                await model.refreshSharedLibraryBooks(libraryID, using: connection)
            } catch {
                guard model.server === connection, connection.account == account else { return }
                model.showError(error)
            }
        }
    }

    private func registerSharedUndo(_ receipt: CatalogUndo?, connection: BookDockServer, account: ServerAccount, libraryID: String) {
        guard let receipt else { return }
        undoManager?.registerUndo(withTarget: model) { model in
            Task { @MainActor in
                guard model.server === connection, connection.account == account else { return }
                do {
                    try await connection.undoCatalogMutation(receipt)
                    await model.refreshSharedLibraryBooks(libraryID, using: connection)
                    await loadServerDetailIfNeeded(force: true)
                } catch {
                    guard model.server === connection, connection.account == account else { return }
                    model.showError(error)
                }
            }
        }
    }

    private func registerPrivateUndo(_ receipt: CatalogUndo?, connection: BookDockServer, account: ServerAccount) {
        guard let receipt else { return }
        undoManager?.registerUndo(withTarget: model) { model in
            Task { @MainActor in
                guard model.server === connection, connection.account == account else { return }
                do {
                    try await connection.undoCatalogMutation(receipt)
                    try await model.reloadActiveContext(using: connection)
                    await loadServerDetailIfNeeded(force: true)
                } catch {
                    guard model.server === connection, connection.account == account else { return }
                    model.showError(error)
                }
            }
        }
    }

    private func loadServerDetail(force: Bool = false) async throws {
        guard let serverBook = book.serverBook else { throw ServerError.invalidResponse }
        loadingDetail = true
        defer { loadingDetail = false }
        serverDetail = try await model.loadServerBookDetail(for: serverBook.id, force: force)
    }

    private func updateStatus(_ status: ReaderReadStatus) {
        guard !updatingStatus else { return }
        updatingStatus = true
        Task {
            defer { updatingStatus = false }
            do {
                try await model.setReadStatus(status, for: book)
                await loadServerDetailIfNeeded(force: true)
            } catch {
                model.showError(error)
            }
        }
    }

    private func collectBook(_ serverBook: ServerBook) {
        guard !collecting, !alreadyCollected else { return }
        collecting = true
        Task {
            defer { collecting = false }
            do {
                let alreadyExists = try await model.collectSharedBook(serverBook)
                if let versionID = serverBook.sharedVersionLinkId { collectedVersionIDs.insert(versionID) }
                model.showToast(.success, alreadyExists ? bookDockText("已在个人书库中") : bookDockText("已加入个人书库"))
            } catch {
                model.showError(error)
            }
        }
    }

    private func splitDateMetric(_ value: String) -> (primary: String, secondary: String?) {
        let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
        let parts = trimmed.split(separator: "-", omittingEmptySubsequences: false).map(String.init)
        guard parts.count >= 2, parts[0].count == 4 else {
            return (trimmed, nil)
        }
        let year = "\(parts[0])年"
        if parts.count >= 3, let month = Int(parts[1]), let day = Int(parts[2]) {
            return (year, "\(month)月\(day)日")
        }
        if let month = Int(parts[1]) {
            return (year, "\(month)月")
        }
        return (year, nil)
    }

    private func formatISODate(_ ms: Int) -> String {
        let date = Date(timeIntervalSince1970: TimeInterval(ms) / 1000)
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter.string(from: date)
    }

    private func formatPublishedDate(_ value: String) -> String {
        let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
        let pattern = #"^(\d{4}-\d{2}-\d{2})[T ]\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?(?:Z|[+-]\d{2}:?\d{2})?$"#
        if let regex = try? NSRegularExpression(pattern: pattern, options: [.caseInsensitive]),
           let match = regex.firstMatch(in: trimmed, range: NSRange(trimmed.startIndex..., in: trimmed)),
           let range = Range(match.range(at: 1), in: trimmed) {
            return String(trimmed[range])
        }
        return trimmed
    }

    private func languageMetricCode(_ lang: String) -> String {
        let normalized = lang.replacingOccurrences(of: "_", with: "-").trimmingCharacters(in: .whitespacesAndNewlines)
        let primary = normalized.split(separator: "-").first.map(String.init) ?? normalized
        return primary.uppercased()
    }

    private func formatLanguage(_ lang: String) -> String {
        let normalized = lang.replacingOccurrences(of: "_", with: "-").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !normalized.isEmpty else { return lang }
        let lower = normalized.lowercased()
        if lower == "zh-cn" || lower.hasPrefix("zh-hans") { return "简体中文" }
        if lower == "zh-tw" || lower == "zh-hk" || lower.hasPrefix("zh-hant") { return "繁體中文" }
        if lower.hasPrefix("en") { return "English" }
        if lower.hasPrefix("ja") { return "日本語" }
        if let localized = Locale.current.localizedString(forIdentifier: normalized), !localized.isEmpty {
            return localized
        }
        return lang
    }

}

private struct BookShareContext: Identifiable {
    let id: String
    let versionID: String
    let libraryID: String?
    let title: String
    let versionLabel: String?
    let format: String
    let userId: String

    var badge: String {
        [versionLabel, format.uppercased()]
            .compactMap { $0 }
            .filter { !$0.isEmpty }
            .joined(separator: " · ")
    }
}

private struct BookShareSheet: View {
    private enum Confirmation {
        case regenerate
        case revoke
    }

    @Bindable var model: AppModel
    let context: BookShareContext

    @Environment(\.dismiss) private var dismiss
    @State private var link: BookShareLink?
    @State private var loading = true
    @State private var loadFailed = false
    @State private var draft: BookShareDuration?
    @State private var confirmation: Confirmation?
    @State private var mutating = false
    @State private var copiedUrl: String?
    @State private var copyResetTask: Task<Void, Never>?
    @State private var lastDuration: BookShareDuration

    init(model: AppModel, context: BookShareContext) {
        self.model = model
        self.context = context
        let saved = UserDefaults.standard.string(forKey: "bd-book-share-duration:\(context.userId)")
        _lastDuration = State(initialValue: saved.flatMap(BookShareDuration.init(rawValue:)) ?? .week)
    }

    private static let expiryFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateStyle = .medium
        formatter.timeStyle = .short
        return formatter
    }()

    private var active: BookShareLink? {
        guard let link else { return nil }
        guard let expiresAt = link.expiresAt else { return link }
        return expiresAt > Int(Date().timeIntervalSince1970 * 1000) ? link : nil
    }

    private var duration: BookShareDuration {
        draft ?? active?.duration ?? lastDuration
    }

    private var durationBinding: Binding<BookShareDuration> {
        Binding(get: { duration }, set: { draft = $0 })
    }

    private var resolvedURL: String? {
        guard let active else { return nil }
        guard let base = model.server?.baseURL,
              let resolved = URL(string: active.url, relativeTo: base)?.absoluteURL else {
            return active.url
        }
        return resolved.absoluteString
    }

    var body: some View {
        NavigationStack {
            Form {
                if loading {
                    Section {
                        HStack {
                            Spacer()
                            ProgressView()
                            Spacer()
                        }
                    }
                } else if loadFailed {
                    Section {
                        Text(bookDockText("无法获取下载链接。"))
                            .font(.footnote)
                            .foregroundStyle(.red)
                        Button(bookDockText("重试")) {
                            Task { await loadLink(showLoading: true) }
                        }
                    }
                } else {
                    Section {
                        VStack(alignment: .leading, spacing: 6) {
                            HStack(spacing: 8) {
                                Text(context.title)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.primary)
                                    .lineLimit(1)
                                if !context.badge.isEmpty {
                                    Text(context.badge)
                                        .font(.caption2.weight(.semibold))
                                        .foregroundStyle(.secondary)
                                        .padding(.horizontal, 6)
                                        .padding(.vertical, 2)
                                        .background(Color(.tertiarySystemFill), in: Capsule())
                                }
                                Spacer(minLength: 0)
                            }
                            Text(bookDockText("任何拿到链接的人都可以免登录下载此文件。"))
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        }
                        .listRowInsets(EdgeInsets(top: 4, leading: 4, bottom: 4, trailing: 4))
                        .listRowBackground(Color.clear)
                    }

                    Section {
                        Picker(bookDockText("有效期"), selection: durationBinding) {
                            ForEach(BookShareDuration.allCases) { value in
                                Text(value.label).tag(value)
                            }
                        }
                        .pickerStyle(.segmented)
                        .disabled(mutating)
                        .listRowInsets(EdgeInsets(top: 0, leading: 0, bottom: 0, trailing: 0))
                        .listRowBackground(Color.clear)
                    } header: {
                        Text(bookDockText("有效期"))
                    }

                    if let active, let url = resolvedURL {
                        Section {
                            HStack(spacing: 4) {
                                Text(url)
                                    .font(.system(.caption, design: .monospaced))
                                    .foregroundStyle(.primary)
                                    .textSelection(.enabled)
                                    .lineLimit(1)
                                    .truncationMode(.middle)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .contentShape(Rectangle())
                                    .onTapGesture {
                                        copy(url)
                                    }

                                Button {
                                    confirmation = .regenerate
                                } label: {
                                    Image(systemName: "arrow.clockwise")
                                        .font(.system(size: 14, weight: .medium))
                                        .foregroundStyle(.primary)
                                        .frame(width: 32, height: 32)
                                        .background(Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                                        .frame(minWidth: 44, minHeight: 44)
                                        .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)
                                .disabled(mutating)
                                .accessibilityLabel(bookDockText("重新生成链接"))

                                Button {
                                    copy(url)
                                } label: {
                                    Image(systemName: copiedUrl == url ? "checkmark" : "doc.on.doc")
                                        .font(.system(size: 14, weight: .medium))
                                        .foregroundStyle(copiedUrl == url ? .green : .primary)
                                        .frame(width: 32, height: 32)
                                        .background(Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                                        .frame(minWidth: 44, minHeight: 44)
                                        .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)
                                .disabled(mutating)
                                .accessibilityLabel(copiedUrl == url ? bookDockText("已复制") : bookDockText("复制链接"))
                            }
                            .listRowInsets(EdgeInsets(top: 6, leading: 14, bottom: 6, trailing: 6))
                        } header: {
                            Text(bookDockText("下载链接"))
                        } footer: {
                            HStack(spacing: 4) {
                                Image(systemName: "clock")
                                    .font(.caption2)
                                Text(expirationText(active.expiresAt))
                            }
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                        }

                        Section {
                            Button(role: .destructive) {
                                confirmation = .revoke
                            } label: {
                                Text(bookDockText("撤销链接"))
                                    .frame(maxWidth: .infinity)
                            }
                            .disabled(mutating)
                        }
                    }
                }
            }
            .navigationTitle(bookDockText("分享链接"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("关闭")) { dismiss() }
                }
            }
            .safeAreaInset(edge: .bottom) {
                if !loading && !loadFailed && active == nil {
                    VStack(spacing: 0) {
                        Divider()
                        Button {
                            Task { await generate(replace: false) }
                        } label: {
                            Group {
                                if mutating {
                                    ProgressView()
                                        .tint(.white)
                                } else {
                                    Text(bookDockText("生成链接"))
                                }
                            }
                            .font(.subheadline.weight(.semibold))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 4)
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(.blue)
                        .controlSize(.regular)
                        .disabled(mutating)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 12)
                        .background(.bar)
                    }
                }
            }
            .confirmationDialog(
                confirmationTitle,
                isPresented: Binding(
                    get: { confirmation != nil },
                    set: { if !$0 { confirmation = nil } }
                ),
                titleVisibility: .visible,
                presenting: confirmation
            ) { action in
                Button(confirmationActionLabel(action), role: .destructive) {
                    Task { await confirm(action) }
                }
                .disabled(mutating)
                Button(bookDockText("取消"), role: .cancel) {}
            } message: { action in
                Text(confirmationMessage(action))
            }
        }
        .presentationDetents([.medium, .large])
        .task {
            await loadLink(showLoading: true)
        }
        .task(id: active?.expiresAt) {
            await waitForExpiry()
        }
        .onDisappear {
            copyResetTask?.cancel()
        }
    }

    private var confirmationTitle: String {
        switch confirmation {
        case .regenerate: return bookDockText("重新生成链接")
        case .revoke: return bookDockText("撤销链接")
        case nil: return ""
        }
    }

    private func confirmationActionLabel(_ action: Confirmation) -> String {
        switch action {
        case .regenerate: return bookDockText("重新生成")
        case .revoke: return bookDockText("确认撤销")
        }
    }

    private func confirmationMessage(_ action: Confirmation) -> String {
        switch action {
        case .regenerate: return bookDockText("确定要重新生成吗？新链接生成后，旧链接将立即失效。")
        case .revoke: return bookDockText("确定要撤销吗？撤销后，已收到该链接的人将无法继续下载。")
        }
    }

    private func expirationText(_ expiresAt: Int?) -> String {
        guard let expiresAt else { return bookDockText("永久有效") }
        let date = Date(timeIntervalSince1970: Double(expiresAt) / 1000)
        return bookDockText("\(Self.expiryFormatter.string(from: date)) 到期")
    }

    private func loadLink(showLoading: Bool) async {
        guard let server = model.server else {
            link = nil
            loadFailed = true
            if showLoading { loading = false }
            return
        }
        if showLoading {
            loading = true
            loadFailed = false
        }
        defer {
            if showLoading { loading = false }
        }
        do {
            let result = try await server.bookShare(versionID: context.versionID, libraryID: context.libraryID)
            guard server === model.server, !Task.isCancelled else { return }
            link = result
            loadFailed = false
        } catch {
            guard !BookDockServer.isCancellation(error) else { return }
            guard server === model.server else { return }
            link = nil
            loadFailed = true
        }
    }

    private func waitForExpiry() async {
        guard let expiresAt = active?.expiresAt else { return }
        let remaining = expiresAt - Int(Date().timeIntervalSince1970 * 1000)
        guard remaining > 0 else { return }
        try? await Task.sleep(for: .milliseconds(remaining))
        guard !Task.isCancelled else { return }
        await loadLink(showLoading: false)
    }

    private func copy(_ url: String) {
        UIPasteboard.general.string = url
        copiedUrl = url
        copyResetTask?.cancel()
        copyResetTask = Task {
            try? await Task.sleep(nanoseconds: 2_000_000_000)
            guard !Task.isCancelled else { return }
            if copiedUrl == url { copiedUrl = nil }
        }
        model.showToast(.success, bookDockText("已复制"))
    }

    private func confirm(_ action: Confirmation) async {
        switch action {
        case .regenerate:
            await generate(replace: true)
        case .revoke:
            await revoke()
        }
        confirmation = nil
    }

    private func generate(replace: Bool) async {
        guard !mutating, let server = model.server else { return }
        mutating = true
        defer { mutating = false }
        do {
            let result = try await server.createBookShare(
                versionID: context.versionID,
                libraryID: context.libraryID,
                duration: duration,
                replace: replace
            )
            guard server === model.server else { return }
            link = result
            loadFailed = false
            draft = nil
            copiedUrl = nil
            copyResetTask?.cancel()
            lastDuration = result.duration
            UserDefaults.standard.set(result.duration.rawValue, forKey: "bd-book-share-duration:\(context.userId)")
            model.showToast(.success, bookDockText(replace ? "已生成新的下载链接，旧链接已失效" : "已生成下载链接"))
        } catch {
            guard !BookDockServer.isCancellation(error) else { return }
            model.showError(error)
        }
    }

    private func revoke() async {
        guard !mutating, let server = model.server else { return }
        mutating = true
        defer { mutating = false }
        do {
            try await server.revokeBookShare(versionID: context.versionID, libraryID: context.libraryID)
            guard server === model.server else { return }
            link = nil
            loadFailed = false
            draft = nil
            copiedUrl = nil
            copyResetTask?.cancel()
            model.showToast(.success, bookDockText("下载链接已撤销"))
        } catch {
            guard !BookDockServer.isCancellation(error) else { return }
            model.showError(error)
        }
    }
}

private struct BookDetailShareSheet: UIViewControllerRepresentable {
    let url: URL
    let onDismiss: () -> Void

    func makeUIViewController(context: Context) -> UIActivityViewController {
        let controller = UIActivityViewController(activityItems: [url], applicationActivities: nil)
        controller.completionWithItemsHandler = { _, _, _, _ in
            onDismiss()
        }
        return controller
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

private struct DetailPressButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed ? 0.97 : 1)
            .opacity(configuration.isPressed ? 0.84 : 1)
            .animation(.easeOut(duration: 0.14), value: configuration.isPressed)
    }
}

private struct MinimalBackButtonRepresentable: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> Controller {
        Controller()
    }

    func updateUIViewController(_ uiViewController: Controller, context: Context) {
        uiViewController.apply()
    }

    final class Controller: UIViewController {
        override func didMove(toParent parent: UIViewController?) {
            super.didMove(toParent: parent)
            apply()
        }

        override func viewWillAppear(_ animated: Bool) {
            super.viewWillAppear(animated)
            apply()
        }

        func apply() {
            var current: UIViewController? = self
            while let vc = current {
                if let nav = vc.navigationController, vc.parent === nav {
                    vc.navigationItem.backButtonDisplayMode = .minimal
                    vc.navigationItem.backButtonTitle = ""
                    return
                }
                current = vc.parent
            }
        }
    }
}

extension View {
    /// Sets `backButtonDisplayMode = .minimal` on the owning navigation item before any push
    /// transition starts, avoiding the back-button position jump caused by `.toolbarRole(.editor)`.
    func minimalBackButton() -> some View {
        background(MinimalBackButtonRepresentable().frame(width: 0, height: 0).accessibilityHidden(true))
    }
}

private struct HeroTitleMinYKey: PreferenceKey {
    static let defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) {
        value = nextValue()
    }
}

private struct DescriptionClampedHeightKey: PreferenceKey {
    static let defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) {
        value = nextValue()
    }
}

private struct DescriptionFullHeightKey: PreferenceKey {
    static let defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) {
        value = nextValue()
    }
}

private struct ExpandableDescriptionBlock: View {
    let text: String
    @Binding var expanded: Bool
    @Binding var isTruncated: Bool

    @State private var clampedHeight: CGFloat = 0
    @State private var fullHeight: CGFloat = 0

    private let lineLimit = 4

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline) {
                Text(bookDockText("简介"))
                    .font(.title3.weight(.bold))
                    .foregroundStyle(.primary)
                Spacer()
                if expanded || isTruncated {
                    Button(expanded ? bookDockText("收起") : bookDockText("展开")) {
                        withAnimation(.easeInOut(duration: 0.2)) {
                            expanded.toggle()
                        }
                    }
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.secondary)
                }
            }

            Text(text)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .lineSpacing(5)
                .lineLimit(expanded ? nil : lineLimit)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(
                    GeometryReader { proxy in
                        ZStack(alignment: .topLeading) {
                            Text(text)
                                .font(.subheadline)
                                .lineSpacing(5)
                                .lineLimit(lineLimit)
                                .fixedSize(horizontal: false, vertical: true)
                                .frame(width: proxy.size.width, alignment: .leading)
                                .background(
                                    GeometryReader { clampedProxy in
                                        Color.clear.preference(key: DescriptionClampedHeightKey.self, value: clampedProxy.size.height)
                                    }
                                )
                            Text(text)
                                .font(.subheadline)
                                .lineSpacing(5)
                                .fixedSize(horizontal: false, vertical: true)
                                .frame(width: proxy.size.width, alignment: .leading)
                                .background(
                                    GeometryReader { fullProxy in
                                        Color.clear.preference(key: DescriptionFullHeightKey.self, value: fullProxy.size.height)
                                    }
                                )
                        }
                        .hidden()
                        .allowsHitTesting(false)
                        .accessibilityHidden(true)
                    }
                )
                .onPreferenceChange(DescriptionClampedHeightKey.self) { next in
                    clampedHeight = next
                    updateTruncation()
                }
                .onPreferenceChange(DescriptionFullHeightKey.self) { next in
                    fullHeight = next
                    updateTruncation()
                }
        }
    }

    private func updateTruncation() {
        guard fullHeight > 0, clampedHeight > 0 else { return }
        let overflows = fullHeight > clampedHeight + 1
        if overflows != isTruncated {
            isTruncated = overflows
        }
    }
}

struct DetailFlowLayout: Layout {
    var spacing: CGFloat = 8
    var alignment: HorizontalAlignment = .leading

    private struct Row {
        var indices: [Int] = []
        var sizes: [CGSize] = []
        var width: CGFloat = 0
        var height: CGFloat = 0
    }

    private func buildRows(maxWidth: CGFloat, subviews: Subviews) -> [Row] {
        var rows: [Row] = []
        var current = Row()

        for (index, subview) in subviews.enumerated() {
            let size = subview.sizeThatFits(.unspecified)
            let nextWidth = current.indices.isEmpty ? size.width : current.width + spacing + size.width
            if !current.indices.isEmpty && nextWidth > maxWidth {
                rows.append(current)
                current = Row(indices: [index], sizes: [size], width: size.width, height: size.height)
            } else {
                current.indices.append(index)
                current.sizes.append(size)
                current.width = nextWidth
                current.height = max(current.height, size.height)
            }
        }
        if !current.indices.isEmpty {
            rows.append(current)
        }
        return rows
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let maxWidth = proposal.width ?? .infinity
        let rows = buildRows(maxWidth: maxWidth, subviews: subviews)
        let totalHeight = rows.reduce(CGFloat(0)) { $0 + $1.height } + CGFloat(max(0, rows.count - 1)) * spacing
        let usedWidth = alignment == .center && maxWidth.isFinite ? maxWidth : (rows.map(\.width).max() ?? 0)
        return CGSize(width: usedWidth, height: totalHeight)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let rows = buildRows(maxWidth: bounds.width, subviews: subviews)
        var y = bounds.minY
        for row in rows {
            var x: CGFloat
            switch alignment {
            case .center:
                x = bounds.minX + max(0, (bounds.width - row.width) / 2)
            case .trailing:
                x = bounds.maxX - row.width
            default:
                x = bounds.minX
            }
            for (i, subviewIndex) in row.indices.enumerated() {
                let size = row.sizes[i]
                subviews[subviewIndex].place(at: CGPoint(x: x, y: y + (row.height - size.height) / 2), proposal: ProposedViewSize(size))
                x += size.width + spacing
            }
            y += row.height + spacing
        }
    }
}

#if DEBUG
private extension LibraryBookItem {
    static var previewDeviceBook: LibraryBookItem {
        let meta = DeviceBookMetadata(
            title: "三体",
            authors: ["刘慈欣"],
            description: "文化大革命如火如荼进行的同时，军方探寻外星文明的绝密计划“红岸工程”取得了突破性进展。但在按下发射键的那一刻，历经劫难的叶文洁没有意识到，她彻底改变了人类的命运。地球文明向宇宙发出的第一声啼鸣，以太阳为中心，以光速向宇宙深处飞驰……",
            publisher: "重庆出版社",
            published: "2008-01",
            language: "zh-CN",
            isbn: "9787536692930",
            subjects: ["科幻", "长篇小说", "雨果奖"],
            series: "地球往事",
            seriesIndex: 1
        )
        let device = DeviceBook(
            id: UUID(),
            title: "三体",
            fileName: "three-body.epub",
            format: "epub",
            createdAt: Int(Date().timeIntervalSince1970 * 1000) - 86_400_000 * 7,
            authors: ["刘慈欣"],
            fileMetadata: meta,
            lastReadAt: Int(Date().timeIntervalSince1970 * 1000) - 3_600_000,
            readFraction: 0.42,
            size: 2_450_000
        )
        return .device(device, readStatus: .reading)
    }
}

#Preview("书籍详情（含分类与标签）") {
    NavigationStack {
        BookDetailView(
            model: .preview(),
            initialBook: .previewDeviceBook,
            previewCategoryPath: ["小说", "科幻"],
            previewTags: ["经典重读", "硬科幻"],
            previewWordCount: 218_000
        )
    }
}

#Preview("书籍详情（极简无分类标签）") {
    NavigationStack {
        BookDetailView(model: .preview(), initialBook: .previewDeviceBook)
    }
}

#Preview("书籍详情（共享书库未加入）") {
    let model = AppModel.preview()
    model.activeLibrary = model.sharedLibraries.first
    var sharedBook = model.serverBooks[0]
    sharedBook.progress = nil
    sharedBook.readStatus = nil
    sharedBook.createdAt = Int(Date().timeIntervalSince1970 * 1000) - 86_400_000 * 5
    sharedBook.sharedLibraryId = model.sharedLibraries.first?.id
    sharedBook.sharedVersionLinkId = "link-1"
    sharedBook.collected = false
    return NavigationStack {
        BookDetailView(
            model: model,
            initialBook: .server(sharedBook, downloaded: false),
            previewCategoryPath: ["小说", "科幻"],
            previewTags: ["共享共读"],
            previewWordCount: 1_554_000
        )
    }
}

#Preview("书籍详情（共享书库已加入）") {
    let model = AppModel.preview()
    model.activeLibrary = model.sharedLibraries.first
    var sharedBook = model.serverBooks[0]
    sharedBook.progress = nil
    sharedBook.readStatus = nil
    sharedBook.createdAt = Int(Date().timeIntervalSince1970 * 1000) - 86_400_000 * 5
    sharedBook.sharedLibraryId = model.sharedLibraries.first?.id
    sharedBook.sharedVersionLinkId = "link-1"
    sharedBook.collected = true
    return NavigationStack {
        BookDetailView(
            model: model,
            initialBook: .server(sharedBook, downloaded: false),
            previewCategoryPath: ["小说", "科幻"],
            previewTags: ["共享共读"],
            previewWordCount: 1_554_000
        )
    }
}

#Preview("共享作品的两个版本") {
    let data = Data("""
    {
      "id": "sample-work", "title": "山间笔记", "defaultVersionLinkId": "edition-1",
      "categoryPath": ["自然"], "tags": ["散文"],
      "versions": [
        {"id": "edition-1", "bookVersionId": "book-1", "name": "初版", "format": "epub", "status": "published",
         "effective": {"title": "山间笔记", "description": "早春的山间记录。"}},
        {"id": "edition-2", "bookVersionId": "book-2", "name": "增订版", "format": "epub", "status": "published",
         "effective": {"title": "山间笔记·增订版", "description": "增加了夏季的徒步记录。"}}
      ]
    }
    """.utf8)
    if let work = try? JSONDecoder().decode(BookDockServer.CatalogPage.Work.self, from: data),
       let version = work.versions.first {
        NavigationStack {
            BookDetailView(model: .preview(), initialBook: .server(work.serverBook(for: version, libraryID: "preview"), downloaded: false),
                           previewSharedWork: work)
        }
    }
}
#endif
