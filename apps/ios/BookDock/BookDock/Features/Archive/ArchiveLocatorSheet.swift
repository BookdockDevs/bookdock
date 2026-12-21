import SwiftUI

struct ArchiveLocatorReport: Decodable {
    enum Match: String, Decodable, CaseIterable, Identifiable {
        case located, ambiguous, missing, conflict
        var id: String { rawValue }

        var label: String {
            switch self {
            case .located: return bookDockText("可定位")
            case .ambiguous: return bookDockText("多处命中")
            case .missing: return bookDockText("未匹配")
            case .conflict: return bookDockText("位置冲突")
            }
        }

        var tint: Color {
            switch self {
            case .located: return .green
            case .ambiguous: return .orange
            case .missing: return .secondary
            case .conflict: return .red
            }
        }

        var systemImage: String {
            switch self {
            case .located: return "checkmark.circle.fill"
            case .ambiguous: return "exclamationmark.triangle.fill"
            case .missing: return "questionmark.circle"
            case .conflict: return "xmark.octagon.fill"
            }
        }
    }

    struct Item: Decodable, Identifiable {
        let recordId: String
        let text: String
        let state: Match
        let chapter: String?
        let sourceChapter: String?
        let kind: String?
        let color: String?
        let style: String?
        var id: String { recordId }

        init(
            recordId: String,
            text: String,
            state: Match,
            chapter: String?,
            sourceChapter: String?,
            kind: String? = nil,
            color: String? = nil,
            style: String? = nil
        ) {
            self.recordId = recordId
            self.text = text
            self.state = state
            self.chapter = chapter
            self.sourceChapter = sourceChapter
            self.kind = kind
            self.color = color
            self.style = style
        }
    }

    let targetBookVersionId: String
    var previewVersion: String? = nil
    let items: [Item]
}

struct ArchiveLocatorSheet: View {
    private enum Target: Identifiable, Hashable {
        case server(ServerBook)
        case device(DeviceBook)

        var id: String {
            switch self {
            case .server(let book): return book.id
            case .device(let book): return book.id.uuidString
            }
        }

        var title: String {
            switch self {
            case .server(let book): return book.title
            case .device(let book): return book.title
            }
        }

        var author: String? {
            switch self {
            case .server(let book): return book.author
            case .device(let book): return book.displayAuthor
            }
        }

        var format: String {
            switch self {
            case .server(let book): return book.format.uppercased()
            case .device(let book): return book.format.uppercased()
            }
        }

        var subtitle: String {
            [author, format]
                .compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }
                .filter { !$0.isEmpty }
                .joined(separator: " · ")
        }

        var libraryItem: LibraryBookItem {
            switch self {
            case .server(let book): return .server(book, downloaded: false)
            case .device(let book): return .device(book, readStatus: .idle)
            }
        }

        static func == (lhs: Self, rhs: Self) -> Bool {
            lhs.id == rhs.id
        }

        func hash(into hasher: inout Hasher) {
            hasher.combine(id)
        }
    }

    let server: BookDockServer?
    let account: ServerAccount?
    let archiveID: String?
    let model: AppModel?
    let localEntry: ArchiveBookEntry?
    let onMounted: () async -> Void
    var isPreview = false

    @Environment(\.dismiss) private var dismiss
    @State private var search: String
    @State private var books: [Target] = []
    @State private var target: Target?
    @State private var report: ArchiveLocatorReport?
    @State private var localPreview: LocalArchiveMount.Preview?
    @State private var searchCache: [String: (books: [Target], fetchedAt: Date)] = [:]
    @State private var filter: ArchiveLocatorReport.Match?
    @State private var loading = true
    @State private var mounting = false
    @State private var confirming = false
    @State private var error: String?
    @State private var retry = 0

    init(server: BookDockServer, archiveID: String, title: String, isPreview: Bool = false, onMounted: @escaping () async -> Void) {
        self.server = server
        self.account = server.account
        self.archiveID = archiveID
        self.model = nil
        self.localEntry = nil
        self.onMounted = onMounted
        self.isPreview = isPreview
        if isPreview {
            _loading = State(initialValue: false)
            _books = State(initialValue: [.server(ServerBook(id: "sample", title: "示例书籍", format: "epub", revisionId: nil, size: nil))])
        }
        _search = State(initialValue: title)
    }

    init(model: AppModel, entry: ArchiveBookEntry, title: String? = nil, isPreview: Bool = false, onMounted: @escaping () async -> Void) {
        self.server = nil
        self.account = nil
        self.archiveID = nil
        self.model = model
        self.localEntry = entry
        self.onMounted = onMounted
        self.isPreview = isPreview
        if isPreview {
            _loading = State(initialValue: false)
            _books = State(initialValue: [.device(DeviceBook(id: UUID(), title: "示例书籍", fileName: "sample.epub", format: "epub"))])
        }
        _search = State(initialValue: title ?? entry.title)
    }

    fileprivate init(
        server: BookDockServer,
        previewBooks: [ServerBook],
        previewTarget: ServerBook?,
        previewReport: ArchiveLocatorReport?
    ) {
        self.server = server
        self.account = server.account
        self.archiveID = "preview"
        self.model = nil
        self.localEntry = nil
        self.onMounted = {}
        self.isPreview = true
        _loading = State(initialValue: false)
        _books = State(initialValue: previewBooks.map(Target.server))
        _target = State(initialValue: previewTarget.map(Target.server))
        _report = State(initialValue: previewReport)
        _search = State(initialValue: previewBooks.first?.title ?? "")
    }

    private var isLocal: Bool { localEntry != nil }

    var body: some View {
        NavigationStack {
            List {
                if loading && books.isEmpty {
                    VStack(spacing: 10) {
                        ProgressView()
                        Text(bookDockText("正在检索书库…"))
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 36)
                    .listRowBackground(Color.clear)
                    .listRowSeparator(.hidden)
                } else if let error {
                    errorRow(error)
                } else if books.isEmpty {
                    ContentUnavailableView(
                        bookDockText("没有找到可用的书"),
                        systemImage: "books.vertical"
                    )
                    .listRowBackground(Color.clear)
                    .listRowSeparator(.hidden)
                } else {
                    ForEach(books) { book in
                        Button {
                            report = nil
                            localPreview = nil
                            filter = nil
                            error = nil
                            loading = true
                            target = book
                        } label: {
                            HStack(spacing: 12) {
                                BookCoverView(
                                    book: book.libraryItem,
                                    server: server,
                                    compact: true,
                                    cornerRadius: 4
                                )
                                .frame(width: 34, height: 50)
                                .shadow(color: .black.opacity(0.08), radius: 2, y: 1)

                                VStack(alignment: .leading, spacing: 3) {
                                    Text(book.title)
                                        .font(.subheadline.weight(.medium))
                                        .foregroundStyle(.primary)
                                        .lineLimit(1)
                                    if !book.subtitle.isEmpty {
                                        Text(book.subtitle)
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                            .lineLimit(1)
                                    }
                                }

                                Spacer(minLength: 4)

                                Image(systemName: "chevron.right")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.tertiary)
                            }
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .listStyle(.insetGrouped)
            .searchable(text: $search, prompt: bookDockText("搜索书名或作者"))
            .navigationTitle(isLocal ? bookDockText("关联到已有本机书籍") : bookDockText("关联书籍"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) { dismiss() }
                }
            }
            .navigationDestination(item: $target) { selectedTarget in
                reportView(selectedTarget)
            }
            .task(id: [search, String(retry)]) {
                if !isPreview { await searchBooks(search) }
            }
        }
        .interactiveDismissDisabled(mounting)
    }

    private func reportView(_ target: Target) -> some View {
        List {
            Section {
                HStack(spacing: 12) {
                    BookCoverView(
                        book: target.libraryItem,
                        server: server,
                        compact: true,
                        cornerRadius: 5
                    )
                    .frame(width: 40, height: 58)
                    .shadow(color: .black.opacity(0.1), radius: 3, y: 1)

                    VStack(alignment: .leading, spacing: 4) {
                        Text(target.title)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.primary)
                            .lineLimit(2)
                        if !target.subtitle.isEmpty {
                            Text(target.subtitle)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    Spacer(minLength: 0)
                }
                .padding(.vertical, 2)
            }

            if loading {
                Section {
                    VStack(spacing: 10) {
                        ProgressView()
                        Text(bookDockText("正在读取正文并逐条匹配…"))
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 28)
                }
            } else if let error {
                Section {
                    errorRow(error)
                }
            } else if let report {
                let filteredItems = report.items.filter { filter == nil || $0.state == filter }
                Section {
                    locatorStatsStrip(report)
                        .listRowInsets(EdgeInsets(top: 10, leading: 12, bottom: 10, trailing: 12))
                        .listRowBackground(Color.clear)
                }

                if report.items.isEmpty {
                    Section {
                        ContentUnavailableView(
                            bookDockText("没有需要定位的笔记"),
                            systemImage: "note.text"
                        )
                        .padding(.vertical, 12)
                    }
                } else if filteredItems.isEmpty {
                    Section {
                        ContentUnavailableView(
                            bookDockText("当前筛选条件下没有记录"),
                            systemImage: "line.3.horizontal.decrease.circle"
                        )
                        .padding(.vertical, 12)
                    }
                } else {
                    Section {
                        ForEach(filteredItems) { item in
                            locatorItemRow(item)
                        }
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(bookDockText("匹配预览"))
        .navigationBarTitleDisplayMode(.inline)
        .safeAreaInset(edge: .bottom) {
            VStack(spacing: 0) {
                Divider()
                Button {
                    confirming = true
                } label: {
                    Group {
                        if mounting {
                            HStack(spacing: 8) {
                                ProgressView()
                                    .tint(.white)
                                Text(bookDockText("正在关联…"))
                            }
                        } else {
                            Text(bookDockText("确认关联"))
                        }
                    }
                    .font(.headline)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 6)
                }
                .buttonStyle(.borderedProminent)
                .tint(.blue)
                .controlSize(.regular)
                .disabled(report?.targetBookVersionId != target.id || loading || mounting || error != nil)
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
                .background(.bar)
            }
        }
        .confirmationDialog(bookDockText("确认关联"), isPresented: $confirming, titleVisibility: .visible) {
            Button(bookDockText("确认关联")) { Task { await mount(target) } }
            Button(bookDockText("取消"), role: .cancel) {}
        } message: {
            Text(bookDockText("笔记、书评与阅读时长会迁移到所选书籍。无法定位的笔记仍可在档案中查看。"))
        }
        .task(id: [target.id, String(retry)]) {
            if isPreview {
                if report == nil {
                    report = ArchiveLocatorReport(targetBookVersionId: target.id, items: [])
                }
                loading = false
                return
            }
            report = nil
            localPreview = nil
            loading = true
            error = nil
            defer { if !Task.isCancelled { loading = false } }
            do {
                if let localEntry {
                    guard case .device(let device) = target else { return }
                    let preview = try await LocalArchiveMount.report(entryID: localEntry.id, targetBookID: device.id)
                    guard !Task.isCancelled, self.target?.id == target.id else { return }
                    let found = preview.report
                    let marks = Dictionary(preview.entry.marks.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
                    let built = ArchiveLocatorReport(
                        targetBookVersionId: found.targetBookVersionId,
                        items: found.items.compactMap { item in
                            guard let state = ArchiveLocatorReport.Match(rawValue: item.state) else { return nil }
                            return ArchiveLocatorReport.Item(
                                recordId: item.recordId,
                                text: item.text,
                                state: state,
                                chapter: item.chapter,
                                sourceChapter: item.sourceChapter,
                                kind: marks[item.recordId]?.type == .note ? "idea" : "highlight",
                                color: marks[item.recordId]?.color,
                                style: marks[item.recordId]?.style
                            )
                        }
                    )
                    localPreview = preview
                    report = built
                } else if let server, let archiveID {
                    guard let account, server.account == account else { throw ServerError.status(403) }
                    let found: ArchiveLocatorReport = try await server.interactionWrite(
                        "POST", ["reading-imports", "archives", archiveID, "locator-report"],
                        ["targetBookVersionId": target.id]
                    )
                    guard !Task.isCancelled, server.account == account, self.target?.id == target.id else { return }
                    report = found
                }
            } catch {
                if !Task.isCancelled { self.error = BookDockServer.userFacingMessage(for: error) }
            }
        }
    }

    private func locatorStatsStrip(_ report: ArchiveLocatorReport) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                statChip(title: bookDockText("全部"), count: report.items.count, tint: .blue, selected: filter == nil) {
                    filter = nil
                }
                ForEach(ArchiveLocatorReport.Match.allCases) { match in
                    let count = report.items.filter { $0.state == match }.count
                    statChip(title: match.label, count: count, tint: match.tint, selected: filter == match) {
                        filter = match
                    }
                }
            }
            .padding(.horizontal, 4)
        }
    }

    private func statChip(title: String, count: Int, tint: Color, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 3) {
                Text("\(count)")
                    .font(.headline.monospacedDigit())
                    .foregroundStyle(selected ? .white : .primary)
                Text(title)
                    .font(.caption2.weight(.medium))
                    .foregroundStyle(selected ? .white.opacity(0.9) : .secondary)
                    .lineLimit(1)
            }
            .frame(minWidth: 64)
            .padding(.horizontal, 10)
            .padding(.vertical, 8)
            .background(
                selected ? tint : Color(.secondarySystemGroupedBackground),
                in: RoundedRectangle(cornerRadius: 10, style: .continuous)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .strokeBorder(selected ? Color.clear : Color.primary.opacity(0.08), lineWidth: 0.5)
            )
        }
        .buttonStyle(.plain)
    }

    private func locatorItemRow(_ item: ArchiveLocatorReport.Item) -> some View {
        let isIdea = item.kind == "idea"
        let markTint = annotationTint(for: item.color)
        return HStack(alignment: .top, spacing: 10) {
            ZStack {
                Color(.tertiarySystemFill)
                Image(systemName: isIdea ? "bubble.left" : "highlighter")
                    .font(.system(size: 11, weight: .medium))
                    .foregroundStyle(markTint)
            }
            .frame(width: 22, height: 22)
            .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))
            .padding(.top, 1)

            VStack(alignment: .leading, spacing: 5) {
                if item.style == "underline" {
                    Text(item.text)
                        .font(.subheadline)
                        .foregroundStyle(.primary)
                        .underline(color: markTint.opacity(0.75))
                        .lineLimit(3)
                } else {
                    Text(item.text)
                        .font(.subheadline)
                        .foregroundStyle(.primary)
                        .lineLimit(3)
                }

                if let chapter = item.chapter ?? item.sourceChapter, !chapter.isEmpty {
                    Text(chapter)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }

            Spacer(minLength: 6)

            Text(item.state.label)
                .font(.caption2.weight(.semibold))
                .foregroundStyle(item.state.tint)
                .padding(.horizontal, 7)
                .padding(.vertical, 3)
                .background(item.state.tint.opacity(0.12), in: Capsule())
        }
        .padding(.vertical, 3)
    }

    private func annotationTint(for color: String?) -> Color {
        switch color?.lowercased() {
        case "yellow", "amber": return .orange
        case "green": return .green
        case "blue": return .blue
        case "pink", "red": return .pink
        case "purple": return .purple
        default: return .secondary
        }
    }

    private func errorRow(_ message: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(message).foregroundStyle(.secondary)
            Button(bookDockText("重试")) { retry += 1 }
        }
    }

    private func searchBooks(_ text: String) async {
        error = nil
        let cacheKey = text.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if let cached = searchCache[cacheKey], Date().timeIntervalSince(cached.fetchedAt) < 30 {
            books = cached.books
            loading = false
            return
        }
        if isLocal {
            do {
                try await Task.sleep(for: .milliseconds(250))
                guard !Task.isCancelled else { return }
                loading = true
                defer { if !Task.isCancelled { loading = false } }
                let raw = cacheKey
                let listed = try DeviceBook.list().filter { book in
                    guard book.deletedAt == nil, book.catalogRemoved != true,
                          book.removeReadingData != true, ["epub", "txt"].contains(book.format) else { return false }
                    guard !raw.isEmpty else { return true }
                    if book.title.lowercased().contains(raw) { return true }
                    return book.displayAuthor?.lowercased().contains(raw) == true
                }
                guard !Task.isCancelled, target == nil else { return }
                let mapped = listed.map(Target.device)
                searchCache[cacheKey] = (mapped, Date())
                books = mapped
            } catch {
                if !Task.isCancelled {
                    self.error = BookDockServer.userFacingMessage(for: error)
                }
            }
            return
        }
        do {
            try await Task.sleep(for: .milliseconds(250))
            guard !Task.isCancelled else { return }
            loading = true
            defer { if !Task.isCancelled { loading = false } }
            guard let server, let archiveID else { throw ServerError.status(401) }
            guard let account, server.account == account else { throw ServerError.status(401) }
            var filter = BookQueryFilter()
            filter.search = text
            let result = try await server.books(filter: filter, limit: 50)
            guard !Task.isCancelled, server.account == account, target == nil else { return }
            let mapped = result.filter { $0.id != archiveID }.map(Target.server)
            searchCache[cacheKey] = (mapped, Date())
            books = mapped
        } catch {
            if !Task.isCancelled && !BookDockServer.isCancellation(error) {
                self.error = BookDockServer.userFacingMessage(for: error)
            }
        }
    }

    private func mount(_ target: Target) async {
        guard !isPreview, !mounting, let report, report.targetBookVersionId == target.id else { return }
        mounting = true
        error = nil
        defer { mounting = false }
        do {
            if let localEntry {
                guard let preview = localPreview, preview.entry.id == localEntry.id, let model else {
                    throw LocalArchiveMountError.archiveChanged
                }
                _ = try model.mountDeviceHistory(preview)
            } else if let server, let archiveID {
                guard let account, server.account == account else { throw ServerError.status(403) }
                struct Receipt: Decodable { let targetBookVersionId: String }
                var body = ["targetBookVersionId": target.id]
                body["previewVersion"] = report.previewVersion
                let receipt: Receipt = try await server.interactionWrite(
                    "POST", ["reading-imports", "archives", archiveID, "mount"],
                    body
                )
                guard server.account == account else { return }
                guard receipt.targetBookVersionId == target.id else { throw ServerError.invalidResponse }
            } else {
                throw ServerError.status(401)
            }
            dismiss()
            await onMounted()
        } catch {
            self.report = nil
            localPreview = nil
            self.error = BookDockServer.userFacingMessage(for: error)
        }
    }
}

#if DEBUG
#Preview("档案 · 关联书籍（选书）") {
    let server = try! BookDockServer(address: "https://example.invalid")
    let sampleBooks = [
        ServerBook(id: "b1", title: "三体", format: "epub", revisionId: nil, size: nil, author: "刘慈欣"),
        ServerBook(id: "b2", title: "置身事内：中国政府与经济发展", format: "epub", revisionId: nil, size: nil, author: "兰小欢"),
        ServerBook(id: "b3", title: "Designing Data-Intensive Applications", format: "txt", revisionId: nil, size: nil, author: "Martin Kleppmann")
    ]
    ArchiveLocatorSheet(server: server, previewBooks: sampleBooks, previewTarget: nil, previewReport: nil)
}

#Preview("档案 · 关联书籍（定位报告）") {
    let server = try! BookDockServer(address: "https://example.invalid")
    let target = ServerBook(id: "b1", title: "三体", format: "epub", revisionId: nil, size: nil, author: "刘慈欣")
    let report = ArchiveLocatorReport(
        targetBookVersionId: "b1",
        items: [
            .init(recordId: "r1", text: "给岁月以文明，而不是给文明以岁月。", state: .located, chapter: "第十二章 · 黑暗森林", sourceChapter: nil, kind: "highlight", color: "yellow", style: "highlight"),
            .init(recordId: "r2", text: "弱小和无知不是生存的障碍，傲慢才是。", state: .ambiguous, chapter: "第十五章 · 威慑纪元", sourceChapter: nil, kind: "idea", color: "blue", style: "highlight"),
            .init(recordId: "r3", text: "这里有一段在旧版译本中存在的批注摘录，当前版本未找到匹配正文。", state: .missing, chapter: nil, sourceChapter: "附录 · 译后记", kind: "highlight", color: "green", style: "underline"),
            .init(recordId: "r4", text: "宇宙就是一座黑暗森林，每个文明都是带枪的猎人。", state: .conflict, chapter: "第九章 · 破壁", sourceChapter: nil, kind: "idea", color: "pink", style: "highlight")
        ]
    )
    ArchiveLocatorSheet(server: server, previewBooks: [target], previewTarget: target, previewReport: report)
}

#Preview("档案 · 关联书籍（无笔记）") {
    let server = try! BookDockServer(address: "https://example.invalid")
    let target = ServerBook(id: "b1", title: "三体", format: "epub", revisionId: nil, size: nil, author: "刘慈欣")
    let report = ArchiveLocatorReport(targetBookVersionId: "b1", items: [])
    ArchiveLocatorSheet(server: server, previewBooks: [target], previewTarget: target, previewReport: report)
}
#endif
