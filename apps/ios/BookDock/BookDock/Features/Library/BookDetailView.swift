import SwiftUI
import UIKit

struct BookDetailView: View {
    @Bindable var model: AppModel
    let initialBook: LibraryBookItem
    var previewCategoryPath: [String]? = nil
    var previewTags: [String]? = nil
    var previewWordCount: Int? = nil

    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.undoManager) private var undoManager

    @State private var serverDetail: ServerBookDetail?
    @State private var sharedDetailMetadata: DeviceBookMetadata?
    @State private var loadingDetail = false
    @State private var descriptionExpanded = false
    @State private var moreInfoExpanded = false
    @State private var showEditSheet = false
    @State private var showCreateShelfAlert = false
    @State private var newShelfName = ""
    @State private var confirmingDelete = false
    @State private var updatingStatus = false
    @State private var collecting = false
    @State private var collectedLocally = false
    @State private var showNavTitle = false
    @State private var showArchive = false
    @State private var exportingOriginal = false
    @State private var exportedOriginalFile: ExportedOriginalFile?
    @State private var confirmingMigrate = false
    @State private var confirmingDuplicateCleanup = false
    @State private var migrating = false
    @State private var showTocRebuildSheet = false

    private struct ExportedOriginalFile: Identifiable {
        let id = UUID()
        let file: CatalogFile
    }

    private var book: LibraryBookItem {
        if initialBook.serverBook?.sharedLibraryId == nil, let serverDetail {
            return model.currentBookItem(for: .server(serverDetail.book, downloaded: initialBook.isDownloaded))
        }
        return model.currentBookItem(for: initialBook)
    }

    private var isEditable: Bool {
        model.isBookEditable(book)
    }

    private var isSharedReadOnly: Bool {
        book.serverBook?.sharedLibraryId != nil
    }

    private var alreadyCollected: Bool {
        collectedLocally || book.serverBook?.collected == true || book.serverBook?.ownsSource == true
    }

    private var hasToolbarMenu: Bool {
        isEditable || book.serverBook != nil || book.isDevice
    }

    private var ambientTint: Color {
        MorandiPalette.palette(for: book.paletteSeed, customID: book.customPaletteId)
            .background(for: colorScheme)
    }

    private var effectiveAuthors: [String] {
        if let device = book.deviceBook {
            return device.authors ?? device.effectiveMetadata.authors ?? []
        }
        if let authors = isSharedReadOnly ? sharedDetailMetadata?.authors ?? book.serverBook?.sharedMetadata?.authors : serverDetail?.authors,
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
        let metadata = isSharedReadOnly ? sharedDetailMetadata ?? book.serverBook?.sharedMetadata : serverDetail?.metadata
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
        case .reading: return "book"
        case .finished: return "checkmark.circle"
        case .abandoned: return "xmark.circle"
        }
    }

    private struct MetricItem: Identifiable {
        let id: String
        let label: String
        let value: String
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

        items.append(MetricItem(
            id: "format",
            label: bookDockText("格式"),
            value: book.format.uppercased()
        ))

        if let size = formattedSize {
            items.append(MetricItem(
                id: "size",
                label: bookDockText("大小"),
                value: size
            ))
        }

        let wordCount = isSharedReadOnly ? book.serverBook?.sharedWordCount : serverDetail?.wordCount
        if let words = wordCount ?? previewWordCount, words > 0 {
            let formatted = words >= 10_000
                ? String(format: "%.1f万字", Double(words) / 10_000)
                : "\(words)\(bookDockText("字"))"
            items.append(MetricItem(
                id: "words",
                label: bookDockText("字数"),
                value: formatted
            ))
        }

        if let published = meta.published, !published.isEmpty {
            items.append(MetricItem(
                id: "published",
                label: bookDockText("出版日期"),
                value: formatPublishedDate(published)
            ))
        }

        if let publisher = meta.publisher, !publisher.isEmpty {
            items.append(MetricItem(
                id: "publisher",
                label: bookDockText("出版社"),
                value: publisher
            ))
        }

        if items.count < 3, let createdAt = book.createdAt {
            items.append(MetricItem(
                id: "createdAt",
                label: bookDockText("添加时间"),
                value: formatISODate(createdAt)
            ))
        }

        return items
    }

    private var secondaryInfoRows: [InfoRow] {
        let metricIDs = Set(highlightMetrics.map(\.id))
        var rows: [InfoRow] = []
        let meta = effectiveMetadata
        if !metricIDs.contains("publisher"), let publisher = meta.publisher, !publisher.isEmpty {
            rows.append(InfoRow(id: "publisher", label: bookDockText("出版社"), value: publisher, copyable: false))
        }
        if !metricIDs.contains("published"), let published = meta.published, !published.isEmpty {
            rows.append(InfoRow(id: "published", label: bookDockText("出版日期"), value: formatPublishedDate(published), copyable: false))
        }
        if let language = meta.language, !language.isEmpty {
            rows.append(InfoRow(id: "language", label: bookDockText("语言"), value: formatLanguage(language), copyable: false))
        }
        if let isbn = meta.isbn, !isbn.isEmpty {
            rows.append(InfoRow(id: "isbn", label: "ISBN", value: isbn, copyable: true))
        }
        if !metricIDs.contains("createdAt"), let createdAt = book.createdAt {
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

    private var hasTaxonomyChips: Bool {
        membership.categoryPath != nil || !membership.tags.isEmpty
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                heroSection

                VStack(alignment: .leading, spacing: 22) {
                    if trimmedDescription != nil || hasTaxonomyChips {
                        contentOverviewSection
                    }

                    if !highlightMetrics.isEmpty {
                        Divider()
                        metricsStripSection
                    }

                    if hasMoreInfo {
                        Divider()
                        moreInfoSection
                    }

                    Divider()
                    BookReviewSectionView(book: book, server: model.server)
                }
                .padding(.horizontal, 20)
                .padding(.top, 20)
                .padding(.bottom, 36)
            }
        }
        .background {
            ZStack(alignment: .top) {
                Color(.systemBackground)
                LinearGradient(
                    stops: [
                        .init(color: ambientTint.opacity(colorScheme == .dark ? 0.55 : 0.5), location: 0),
                        .init(color: ambientTint.opacity(colorScheme == .dark ? 0.2 : 0.18), location: 0.58),
                        .init(color: Color(.systemBackground).opacity(0), location: 1)
                    ],
                    startPoint: .top,
                    endPoint: .bottom
                )
                .frame(height: 360)
            }
            .ignoresSafeArea()
        }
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
                    Menu {
                        if isEditable {
                            Button {
                                if book.isDevice || serverDetail != nil {
                                    showEditSheet = true
                                } else {
                                    Task {
                                        do {
                                            try await loadServerDetail()
                                            showEditSheet = true
                                        } catch {
                                            model.alertMessage = error.localizedDescription
                                        }
                                    }
                                }
                            } label: {
                                Label(bookDockText("编辑信息"), systemImage: "pencil")
                            }
                            .disabled(loadingDetail)

                            if !isSharedReadOnly {
                                BookShelfMenu(model: model, book: book, onRequestCreateShelf: {
                                    newShelfName = ""
                                    showCreateShelfAlert = true
                                }) {
                                    Task { await loadServerDetailIfNeeded() }
                                }
                            }

                            if book.format.lowercased() == "txt" {
                                Button {
                                    showTocRebuildSheet = true
                                } label: {
                                    Label(bookDockText("重新分章"), systemImage: "list.bullet.indent")
                                }
                            }
                        }

                        if !isSharedReadOnly || alreadyCollected {
                            if isEditable {
                                Divider()
                            }

                            Button {
                                showArchive = true
                            } label: {
                                Label(bookDockText("阅读档案"), systemImage: "clock.arrow.circlepath")
                            }
                        }

                        let hasTransferActions = (book.isDevice || (book.serverBook?.readable == true && model.isConnected))
                            || (book.isDevice && model.isConnected && model.allowsServerUpload)
                            || (book.serverBook != nil)

                        if hasTransferActions && (isEditable || !isSharedReadOnly || alreadyCollected) {
                            Divider()
                        }

                        if let serverBook = book.serverBook {
                            if book.isDownloaded {
                                Button {
                                    model.removeDownload(serverBook)
                                } label: {
                                    Label(bookDockText("移除离线缓存"), systemImage: "icloud.slash")
                                }
                            } else {
                                Button {
                                    model.downloadBook(serverBook)
                                } label: {
                                    Label(bookDockText("离线下载"), systemImage: "arrow.down.circle")
                                }
                            }
                        }

                        if book.isDevice && model.isConnected && model.allowsServerUpload {
                            Button {
                                confirmingMigrate = true
                            } label: {
                                Label(bookDockText("上传到服务器"), systemImage: "icloud.and.arrow.up")
                            }
                            .disabled(migrating)
                        }

                        if book.isDevice || (book.serverBook?.readable == true && model.isConnected) {
                            Button {
                                exportOriginalFile()
                            } label: {
                                Label(bookDockText("导出原文件"), systemImage: "square.and.arrow.up")
                            }
                            .disabled(exportingOriginal)
                        }

                        if isEditable {
                            Divider()

                            Button(role: .destructive) {
                                confirmingDelete = true
                            } label: {
                                Label(bookDockText("移至回收站"), systemImage: "trash")
                            }
                        }
                    } label: {
                        Image(systemName: "ellipsis")
                    }
                    .accessibilityLabel(bookDockText("更多操作"))
                }
            }
        }
        .tint(.primary)
        .task(id: [book.id, book.serverBook?.sharedLibraryId, book.serverBook?.sharedLibraryBookId,
                   book.serverBook?.sharedVersionLinkId, isSharedReadOnly ? book.serverBook?.revisionId : nil]) {
            sharedDetailMetadata = nil
            await loadServerDetailIfNeeded()
        }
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
                rawBookmeta: serverDetail?.rawBookmeta ?? [:],
                isCollectedShared: serverDetail?.isCollectedShared ?? false
            ) {
                Task { await loadServerDetailIfNeeded() }
            }
        }
        .alert(bookDockText("新建书架"), isPresented: $showCreateShelfAlert) {
            TextField(bookDockText("书架名称"), text: $newShelfName)
            Button(bookDockText("创建")) {
                let name = newShelfName.trimmingCharacters(in: .whitespacesAndNewlines)
                guard !name.isEmpty else { return }
                Task {
                    do {
                        let created = try await model.createShelf(name: name, forceDevice: !model.isConnected)
                        try await model.updateBookOrganization(for: book, shelfID: .set(created.id))
                        await loadServerDetailIfNeeded()
                    } catch {
                        model.alertMessage = error.localizedDescription
                    }
                }
            }
            Button(bookDockText("取消"), role: .cancel) {}
        }
        .sheet(item: $exportedOriginalFile) { item in
            BookDetailShareSheet(url: item.file.url) {
                try? FileManager.default.removeItem(at: item.file.url)
            }
        }
        .sheet(isPresented: $showTocRebuildSheet) {
            BookTocRebuildSheet(model: model, book: book) {
                Task { await loadServerDetailIfNeeded() }
            }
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
        .alert(
            bookDockText("将《\(book.title)》移至回收站？"),
            isPresented: $confirmingDelete
        ) {
            Button(bookDockText("移至回收站"), role: .destructive) {
                Task {
                    do {
                        try await model.moveToTrash(book, undoManager: undoManager)
                        dismiss()
                    } catch {
                        model.alertMessage = error.localizedDescription
                    }
                }
            }
            Button(bookDockText("取消"), role: .cancel) {}
        } message: {
            Text(bookDockText("可在“最近删除”中恢复。"))
        }
    }

    private var heroSection: some View {
        VStack(spacing: 0) {
            BookCoverView(book: book, server: model.server)
                .frame(width: 116)
                .shadow(color: .black.opacity(colorScheme == .dark ? 0.45 : 0.16), radius: 16, y: 10)
                .shadow(color: .black.opacity(0.06), radius: 3, y: 2)
                .padding(.top, 10)

                VStack(spacing: 4) {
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
                            .tracking(0.4)
                            .foregroundStyle(.secondary)
                            .padding(.bottom, 3)
                        }
                        .buttonStyle(.plain)
                    }

                    Text(book.title)
                        .font(.system(size: 24, weight: .bold))
                        .foregroundStyle(.primary)
                        .multilineTextAlignment(.center)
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
                        .padding(.top, 2)
                    }

                    if loadingDetail {
                        ProgressView()
                            .controlSize(.small)
                            .padding(.top, 4)
                    }
                }
                .padding(.top, 18)
                .padding(.horizontal, 12)

                HStack(spacing: 10) {
                    Button {
                        model.openBook(book)
                    } label: {
                        HStack(spacing: 8) {
                            Image(systemName: "book.fill")
                                .font(.footnote.weight(.semibold))
                            if let percent = book.progressPercent {
                                Text(bookDockText("继续阅读"))
                                Rectangle()
                                    .fill(Color(.systemBackground).opacity(0.3))
                                    .frame(width: 1, height: 12)
                                Text("\(percent)%")
                                    .monospacedDigit()
                            } else {
                                Text(bookDockText("开始阅读"))
                            }
                        }
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(Color(.systemBackground))
                        .frame(maxWidth: .infinity)
                        .frame(height: 46)
                        .background(Color.primary, in: Capsule())
                        .contentShape(Capsule())
                    }
                    .buttonStyle(DetailPressButtonStyle())

                    if isEditable {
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
                                Circle()
                                    .fill(statusTint)
                                    .frame(width: 6.5, height: 6.5)
                                Text(book.readStatus?.label ?? ReaderReadStatus.idle.label)
                                    .font(.subheadline.weight(.medium))
                                    .foregroundStyle(.primary)
                                Image(systemName: "chevron.up.chevron.down")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(.secondary)
                            }
                            .padding(.horizontal, 16)
                            .frame(height: 46)
                            .background(Color(.systemBackground).opacity(0.85), in: Capsule())
                            .overlay(
                                Capsule()
                                    .strokeBorder(Color.primary.opacity(0.16), lineWidth: 1)
                            )
                            .contentShape(Capsule())
                        }
                        .disabled(updatingStatus)
                    } else if isSharedReadOnly, let serverBook = book.serverBook {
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
                                    .font(.subheadline.weight(.medium))
                            }
                            .foregroundStyle(alreadyCollected ? .secondary : .primary)
                            .padding(.horizontal, 16)
                            .frame(height: 46)
                            .background(Color(.systemBackground).opacity(0.85), in: Capsule())
                            .overlay(
                                Capsule()
                                    .strokeBorder(Color.primary.opacity(alreadyCollected ? 0.1 : 0.16), lineWidth: 1)
                            )
                            .contentShape(Capsule())
                        }
                        .buttonStyle(DetailPressButtonStyle())
                        .disabled(alreadyCollected || collecting || serverBook.sharedVersionLinkId == nil)
                    }
                }
                .padding(.top, 20)
                .padding(.horizontal, 20)
                .padding(.bottom, 16)
            }
            .frame(maxWidth: .infinity)
            .overlay(alignment: .bottom) {
                Divider()
                    .padding(.horizontal, 20)
            }
    }

    private var contentOverviewSection: some View {
        VStack(alignment: .leading, spacing: 14) {
            if let text = trimmedDescription {
                VStack(alignment: .leading, spacing: 10) {
                    HStack(alignment: .firstTextBaseline) {
                        Text(bookDockText("简介"))
                            .font(.headline)
                            .foregroundStyle(.primary)
                        Spacer()
                        if text.count > 90 || text.contains("\n") {
                            Button(descriptionExpanded ? bookDockText("收起") : bookDockText("展开")) {
                                withAnimation(.easeInOut(duration: 0.2)) {
                                    descriptionExpanded.toggle()
                                }
                            }
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                        }
                    }

                    Text(text)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .lineSpacing(5)
                        .lineLimit(descriptionExpanded ? nil : 4)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }

            if hasTaxonomyChips {
                DetailFlowLayout(spacing: 8, alignment: .leading) {
                    if let path = membership.categoryPath {
                        Button {
                            filterLibraryByCategory(path)
                        } label: {
                            HStack(spacing: 5) {
                                Image(systemName: "folder")
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                                Text(path.joined(separator: " / "))
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(.primary.opacity(0.82))
                            }
                            .padding(.horizontal, 10)
                            .padding(.vertical, 6)
                            .background(Color(.secondarySystemBackground), in: Capsule())
                            .overlay(
                                Capsule()
                                    .strokeBorder(Color.primary.opacity(0.1), lineWidth: 0.5)
                            )
                            .contentShape(Capsule())
                        }
                        .buttonStyle(DetailPressButtonStyle())
                    }

                    ForEach(membership.tags, id: \.self) { tag in
                        Button {
                            filterLibraryByTag(tag)
                        } label: {
                            HStack(spacing: 3) {
                                Text("#")
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(.tertiary)
                                Text(tag)
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(.secondary)
                            }
                            .padding(.horizontal, 10)
                            .padding(.vertical, 6)
                            .background(Color(.secondarySystemBackground), in: Capsule())
                            .overlay(
                                Capsule()
                                    .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
                            )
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
        if highlightMetrics.count <= 3 {
            HStack(alignment: .center, spacing: 0) {
                ForEach(Array(highlightMetrics.enumerated()), id: \.element.id) { index, item in
                    if index > 0 {
                        Rectangle()
                            .fill(Color(.separator).opacity(0.6))
                            .frame(width: 0.5, height: 34)
                    }
                    metricColumn(item)
                        .frame(maxWidth: .infinity)
                }
            }
            .padding(.vertical, 2)
        } else {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(alignment: .center, spacing: 0) {
                    ForEach(Array(highlightMetrics.enumerated()), id: \.element.id) { index, item in
                        if index > 0 {
                            Rectangle()
                                .fill(Color(.separator).opacity(0.6))
                                .frame(width: 0.5, height: 34)
                        }
                        metricColumn(item)
                            .frame(minWidth: 92)
                            .padding(.horizontal, 14)
                    }
                }
                .padding(.vertical, 2)
            }
            .padding(.horizontal, -20)
            .contentMargins(.horizontal, 12, for: .scrollContent)
        }
    }

    private func metricColumn(_ item: MetricItem) -> some View {
        VStack(spacing: 5) {
            Text(item.label)
                .font(.caption2)
                .foregroundStyle(.secondary)
            Text(item.value)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(.primary)
                .lineLimit(1)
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

    private func exportOriginalFile() {
        guard !exportingOriginal else { return }
        exportingOriginal = true
        Task {
            defer { exportingOriginal = false }
            do {
                let file = try await CatalogCommands.exportOriginal(book, server: model.server)
                exportedOriginalFile = ExportedOriginalFile(file: file)
            } catch {
                model.alertMessage = error.localizedDescription
            }
        }
    }

    private func migrateBookToServer() {
        guard let deviceBook = book.deviceBook, !migrating else { return }
        migrating = true
        Task {
            defer { migrating = false }
            do {
                let result = try await model.migrateDeviceBook(deviceBook.id, removeDeviceCopy: true)
                if result.removedDeviceCopy {
                    model.showToast(.success, bookDockText("已上传到服务器"))
                    dismiss()
                } else {
                    model.showToast(.info, bookDockText("已上传至服务器，本机副本已保留"))
                }
            } catch let error as ServerError where error.code == "BOOK_DUPLICATE" {
                confirmingDuplicateCleanup = true
            } catch {
                model.alertMessage = error.localizedDescription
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
                model.alertMessage = error.localizedDescription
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

    private func loadServerDetailIfNeeded() async {
        guard let serverBook = book.serverBook, let server = model.server else { return }
        if isSharedReadOnly {
            guard serverBook.sharedLibraryBookId != nil else { return }
            let account = server.account
            if let metadata = try? await server.sharedBookMetadata(for: serverBook),
               !Task.isCancelled, model.server === server, server.account == account {
                sharedDetailMetadata = metadata
            }
        } else {
            try? await loadServerDetail()
        }
    }

    private func loadServerDetail() async throws {
        guard let serverBook = book.serverBook else { throw ServerError.invalidResponse }
        loadingDetail = true
        defer { loadingDetail = false }
        serverDetail = try await model.loadServerBookDetail(for: serverBook.id)
    }

    private func updateStatus(_ status: ReaderReadStatus) {
        guard !updatingStatus else { return }
        updatingStatus = true
        Task {
            defer { updatingStatus = false }
            do {
                try await model.setReadStatus(status, for: book)
                await loadServerDetailIfNeeded()
            } catch {
                model.alertMessage = error.localizedDescription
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
                collectedLocally = true
                model.showToast(.success, alreadyExists ? bookDockText("已在个人书库中") : bookDockText("已加入个人书库"))
            } catch {
                model.alertMessage = error.localizedDescription
            }
        }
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

private struct HeroTitleMinYKey: PreferenceKey {
    static let defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) {
        value = nextValue()
    }
}

private struct DetailFlowLayout: Layout {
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
#endif
