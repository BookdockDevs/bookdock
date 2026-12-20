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
    }

    struct Item: Decodable, Identifiable {
        let recordId: String
        let text: String
        let state: Match
        let chapter: String?
        let sourceChapter: String?
        var id: String { recordId }
    }

    let targetBookVersionId: String
    let items: [Item]
}

struct ArchiveLocatorSheet: View {
    let server: BookDockServer
    let archiveID: String
    let onMounted: () async -> Void
    var isPreview = false

    @Environment(\.dismiss) private var dismiss
    @State private var search: String
    @State private var books: [ServerBook] = []
    @State private var target: ServerBook?
    @State private var report: ArchiveLocatorReport?
    @State private var filter: ArchiveLocatorReport.Match?
    @State private var loading = true
    @State private var mounting = false
    @State private var confirming = false
    @State private var error: String?
    @State private var retry = 0

    init(server: BookDockServer, archiveID: String, title: String, isPreview: Bool = false, onMounted: @escaping () async -> Void) {
        self.server = server
        self.archiveID = archiveID
        self.onMounted = onMounted
        self.isPreview = isPreview
        if isPreview {
            _loading = State(initialValue: false)
            _books = State(initialValue: [ServerBook(id: "sample", title: "示例书籍", format: "epub", revisionId: nil, size: nil)])
        }
        _search = State(initialValue: title)
    }

    var body: some View {
        NavigationStack {
            if let target {
                reportView(target)
            } else {
                List {
                    if loading { ProgressView() }
                    if let error { errorRow(error) }
                    ForEach(books) { book in
                        Button {
                            target = book
                        } label: {
                            VStack(alignment: .leading) {
                                Text(book.title)
                                if let author = book.author, !author.isEmpty {
                                    Text(author).font(.footnote).foregroundStyle(.secondary)
                                }
                            }
                        }
                    }
                    if !loading && error == nil && books.isEmpty {
                        Text(bookDockText("没有找到可用的书")).foregroundStyle(.secondary)
                    }
                }
                .searchable(text: $search, prompt: bookDockText("搜索书名或作者"))
                .navigationTitle(bookDockText("关联书籍"))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button(bookDockText("取消")) { dismiss() }
                    }
                }
                .task(id: [search, String(retry)]) {
                    if !isPreview { await searchBooks(search) }
                }
            }
        }
        .tint(.primary)
        .interactiveDismissDisabled(mounting)
    }

    private func reportView(_ target: ServerBook) -> some View {
        List {
            if loading { ProgressView() }
            if let error { errorRow(error) }
            if let report {
                let filteredItems = report.items.filter { filter == nil || $0.state == filter }
                Section {
                    Picker(bookDockText("定位结果"), selection: $filter) {
                        Text(bookDockText("全部")).tag(nil as ArchiveLocatorReport.Match?)
                        ForEach(ArchiveLocatorReport.Match.allCases) { match in
                            let count = report.items.filter { $0.state == match }.count
                            Text("\(match.label) · \(count)").tag(Optional(match))
                        }
                    }
                    if report.items.isEmpty {
                        Text(bookDockText("没有需要定位的笔记")).foregroundStyle(.secondary)
                    } else if filteredItems.isEmpty {
                        Text(bookDockText("当前筛选条件下没有记录")).foregroundStyle(.secondary)
                    }
                }
                ForEach(filteredItems) { item in
                    VStack(alignment: .leading, spacing: 5) {
                        Text(item.text)
                        Text([item.state.label, item.chapter ?? item.sourceChapter].compactMap { $0 }.joined(separator: " · "))
                            .foregroundStyle(.secondary)
                            .font(.footnote)
                    }
                }
            }
        }
        .navigationTitle(target.title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button(bookDockText("更换目标")) {
                    report = nil
                    filter = nil
                    error = nil
                    self.target = nil
                }
                .disabled(mounting)
            }
            ToolbarItem(placement: .confirmationAction) {
                Button(bookDockText("确认关联")) { confirming = true }
                    .fontWeight(.semibold)
                    .tint(.blue)
                    .disabled(report?.targetBookVersionId != target.id || loading || mounting)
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
                report = ArchiveLocatorReport(targetBookVersionId: target.id, items: [])
                return
            }
            loading = true
            error = nil
            defer { if !Task.isCancelled { loading = false } }
            do {
                let found: ArchiveLocatorReport = try await server.interactionWrite(
                    "POST", ["reading-imports", "archives", archiveID, "locator-report"],
                    ["targetBookVersionId": target.id]
                )
                guard !Task.isCancelled, self.target?.id == target.id else { return }
                report = found
            } catch {
                if !Task.isCancelled { self.error = BookDockServer.userFacingMessage(for: error) }
            }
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
        do {
            try await Task.sleep(for: .milliseconds(250))
            guard !Task.isCancelled else { return }
            loading = true
            defer { if !Task.isCancelled { loading = false } }
            guard let account = server.account else { throw ServerError.status(401) }
            var filter = BookQueryFilter()
            filter.search = text
            let result = try await server.books(filter: filter, limit: 50)
            guard !Task.isCancelled, server.account == account, target == nil else { return }
            books = result.filter { $0.id != archiveID }
        } catch {
            if !Task.isCancelled && !BookDockServer.isCancellation(error) {
                self.error = BookDockServer.userFacingMessage(for: error)
            }
        }
    }

    private func mount(_ target: ServerBook) async {
        guard !isPreview, !mounting, report?.targetBookVersionId == target.id else { return }
        struct Receipt: Decodable { let targetBookVersionId: String }
        mounting = true
        error = nil
        defer { mounting = false }
        do {
            let receipt: Receipt = try await server.interactionWrite(
                "POST", ["reading-imports", "archives", archiveID, "mount"],
                ["targetBookVersionId": target.id]
            )
            guard receipt.targetBookVersionId == target.id else { throw ServerError.invalidResponse }
            dismiss()
            await onMounted()
        } catch {
            self.error = BookDockServer.userFacingMessage(for: error)
        }
    }
}

#if DEBUG
#Preview("档案 · 关联书籍") {
    let server = try! BookDockServer(address: "https://example.invalid")
    ArchiveLocatorSheet(server: server, archiveID: "preview", title: "示例书籍", isPreview: true) {}
}
#endif
