import SwiftUI

struct ArchiveBooksListView: View {
    @Bindable var model: AppModel
    var isPreview = false

    @State private var query: ArchiveBookQuery
    @State private var entries: [ArchiveBookEntry] = []
    @State private var loadedRequest: Request?
    @State private var errorMessage: String?
    @State private var retry = 0
    @State private var showFilterPopover = false

    private struct Request: Equatable {
        let query: ArchiveBookQuery
        let account: ServerAccount?
        let archiveRevision: Int
        let retry: Int
    }

    init(model: AppModel, isPreview: Bool = false, scope: ArchiveDateScope = .init()) {
        self.model = model
        self.isPreview = isPreview
        _query = State(initialValue: ArchiveBookQuery(scope: scope))
        if !isPreview && !scope.isBounded && !model.archiveBooks.isEmpty {
            _entries = State(initialValue: model.archiveBooks)
            _loadedRequest = State(initialValue: Request(
                query: ArchiveBookQuery(scope: scope), account: model.server?.account,
                archiveRevision: model.archiveRevision, retry: 0
            ))
        }
    }

    private var request: Request {
        Request(query: query, account: model.server?.account, archiveRevision: model.archiveRevision, retry: retry)
    }

    private var hasActiveFilters: Bool {
        !query.kinds.isEmpty || !query.statuses.isEmpty || query.tag != nil
    }

    private var displayedEntries: [ArchiveBookEntry] {
        if isPreview {
            return model.archiveBooks.filter {
                (query.kinds.isEmpty || query.count($0) > 0) &&
                    (query.trimmedSearch.isEmpty || $0.title.localizedCaseInsensitiveContains(query.trimmedSearch))
            }.sorted(by: query.precedes)
        }
        if let loadedRequest, loadedRequest.account != request.account || loadedRequest.query != query { return [] }
        return entries
    }

    private var isInitialLoading: Bool {
        !isPreview && loadedRequest != request && displayedEntries.isEmpty
    }

    var body: some View {
        let activeRequest = request
        let visible = displayedEntries
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                if query.scope.isBounded {
                    Text([query.scope.from, query.scope.to == query.scope.from ? nil : query.scope.to]
                        .compactMap { $0 }.joined(separator: " – "))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                if isInitialLoading {
                    DelayedLoadingView(active: true) {
                        VStack(spacing: 0) {
                            ForEach(0..<6, id: \.self) { index in
                                ArchiveBookRowPlaceholder()
                                if index < 5 { Divider().padding(.leading, 62) }
                            }
                        }
                        .skeletonPlaceholder()
                    }
                } else {
                    if visible.isEmpty, let errorMessage {
                        ContentUnavailableView {
                            Label(bookDockText("加载失败"), systemImage: "exclamationmark.triangle")
                        } description: {
                            Text(errorMessage)
                        } actions: {
                            Button(bookDockText("重试")) { retry += 1 }
                        }
                        .padding(.top, 40)
                    } else if visible.isEmpty {
                        ContentUnavailableView {
                            Label(bookDockText(hasActiveFilters || !query.trimmedSearch.isEmpty || query.scope.isBounded ? "未找到匹配的档案" : "暂无阅读记录"), systemImage: "text.book.closed")
                        }
                        .padding(.top, 40)
                    } else {
                        LazyVStack(spacing: 0) {
                            ForEach(visible) { entry in
                                NavigationLink {
                                    BookArchiveView(model: model, entry: entry, isPreview: isPreview)
                                } label: {
                                    ArchiveBookRowView(entry: entry, server: model.server)
                                }
                                .buttonStyle(.plain)
                                if entry.id != visible.last?.id { Divider().padding(.leading, 62) }
                            }
                        }
                    }
                }
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 12)
        }
        .background(Color(.systemBackground))
        .searchable(text: $query.search, prompt: bookDockText("搜索书名"))
        .navigationTitle(bookDockText("全部书籍档案"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button {
                    showFilterPopover.toggle()
                } label: {
                    ZStack(alignment: .topTrailing) {
                        Image(systemName: hasActiveFilters
                              ? "line.3.horizontal.decrease.circle.fill"
                              : "line.3.horizontal.decrease.circle")
                            .foregroundStyle(hasActiveFilters ? Color.accentColor : .primary)
                    }
                }
                .accessibilityLabel(bookDockText("筛选与排序"))
                .popover(isPresented: $showFilterPopover, arrowEdge: .top) {
                    ArchiveBooksFilterPopover(
                        query: $query,
                        hasActiveFilters: hasActiveFilters
                    )
                    .presentationCompactAdaptation(.popover)
                }
            }
        }
        .task(id: activeRequest) {
            guard !isPreview else { return }
            await load(activeRequest)
        }
        .refreshable {
            await load(activeRequest, userInitiated: true)
        }
        .tint(.primary)
    }

    private func load(_ active: Request, userInitiated: Bool = false) async {
        var local: [ArchiveBookEntry] = []
        do {
            if !active.query.trimmedSearch.isEmpty { try await Task.sleep(for: .milliseconds(250)) }
            local = try model.localArchiveBooks(matching: active.query)
            let remote = try await model.accountArchiveBooks(matching: active.query)
            guard !Task.isCancelled, request == active else { return }
            entries = (local + remote).sorted(by: active.query.precedes)
            errorMessage = nil
        } catch {
            guard !Task.isCancelled, request == active, !BookDockServer.isCancellation(error) else { return }
            let denied = (error as? ServerError)?.deniesAccess == true
            let hasSnapshot = !denied && loadedRequest?.account == active.account
                && loadedRequest?.query == active.query && errorMessage == nil
            if denied || displayedEntries.isEmpty {
                entries = local.sorted(by: active.query.precedes)
            }
            errorMessage = hasSnapshot ? nil : BookDockServer.userFacingMessage(for: error)
            if userInitiated, hasSnapshot || !entries.isEmpty {
                model.showError(error)
            }
        }
        loadedRequest = active
    }
}

private struct ArchiveBooksFilterPopover: View {
    @Binding var query: ArchiveBookQuery
    let hasActiveFilters: Bool

    private enum SortDimension: CaseIterable, Identifiable {
        case time, notes, duration, title
        var id: Self { self }

        var label: String {
            switch self {
            case .time: return bookDockText("记录时间")
            case .notes: return bookDockText("笔记数")
            case .duration: return bookDockText("阅读时长")
            case .title: return bookDockText("书名")
            }
        }

        var descSort: ArchiveBookSort {
            switch self {
            case .time: return .recent
            case .notes: return .most
            case .duration: return .duration
            case .title: return .titleDescending
            }
        }

        var ascSort: ArchiveBookSort {
            switch self {
            case .time: return .earliest
            case .notes: return .fewest
            case .duration: return .durationAscending
            case .title: return .title
            }
        }

        var defaultAscending: Bool { self == .title }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                Text(bookDockText("筛选"))
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.primary)
                Spacer()
                if hasActiveFilters {
                    Button {
                        query.kinds.removeAll()
                        query.statuses.removeAll()
                        query.tag = nil
                    } label: {
                        Image(systemName: "arrow.counterclockwise")
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(bookDockText("清除筛选"))
                }
            }

            VStack(alignment: .leading, spacing: 6) {
                Text(bookDockText("排序"))
                    .font(.caption2.weight(.medium))
                    .foregroundStyle(.secondary)
                LazyVGrid(columns: [GridItem(.flexible(), spacing: 6), GridItem(.flexible(), spacing: 6)], spacing: 6) {
                    ForEach(SortDimension.allCases) { dim in
                        let active = query.sort == dim.descSort || query.sort == dim.ascSort
                        let isAsc = query.sort == dim.ascSort
                        Button {
                            if !active {
                                query.sort = dim.defaultAscending ? dim.ascSort : dim.descSort
                            } else {
                                query.sort = isAsc ? dim.descSort : dim.ascSort
                            }
                        } label: {
                            HStack(spacing: 4) {
                                Text(dim.label)
                                    .lineLimit(1)
                                if active {
                                    Image(systemName: isAsc ? "arrow.up" : "arrow.down")
                                        .font(.system(size: 10, weight: .semibold))
                                }
                            }
                            .font(.caption.weight(.medium))
                            .frame(maxWidth: .infinity)
                            .frame(height: 30)
                            .foregroundStyle(active ? Color(.systemBackground) : .primary)
                            .background(
                                active ? Color.primary : Color(.secondarySystemBackground),
                                in: RoundedRectangle(cornerRadius: 8, style: .continuous)
                            )
                        }
                        .buttonStyle(.plain)
                    }
                }
            }

            VStack(alignment: .leading, spacing: 6) {
                Text(bookDockText("记录类型"))
                    .font(.caption2.weight(.medium))
                    .foregroundStyle(.secondary)
                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 6), count: 3), spacing: 6) {
                    filterChip(title: bookDockText("全部"), active: query.kinds.isEmpty) {
                        query.kinds.removeAll()
                    }
                    ForEach(ArchiveRecordKind.allCases) { kind in
                        let active = query.kinds.contains(kind)
                        filterChip(title: kind.label, active: active) {
                            if active {
                                query.kinds.remove(kind)
                            } else {
                                query.kinds.insert(kind)
                                if query.kinds.count == ArchiveRecordKind.allCases.count {
                                    query.kinds.removeAll()
                                }
                            }
                        }
                    }
                }
            }

            VStack(alignment: .leading, spacing: 6) {
                Text(bookDockText("阅读状态"))
                    .font(.caption2.weight(.medium))
                    .foregroundStyle(.secondary)
                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 6), count: 3), spacing: 6) {
                    filterChip(title: bookDockText("全部"), active: query.statuses.isEmpty) {
                        query.statuses.removeAll()
                    }
                    ForEach(ReaderReadStatus.allCases, id: \.self) { status in
                        let active = query.statuses == [status]
                        filterChip(title: status.label, active: active) {
                            query.statuses = active ? [] : [status]
                        }
                    }
                }
            }

            if let tag = query.tag {
                HStack {
                    Text("\(bookDockText("标签")): \(tag)")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    Spacer()
                    Button(bookDockText("清除")) {
                        query.tag = nil
                    }
                    .font(.caption.weight(.medium))
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 7)
                .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
            }
        }
        .padding(14)
        .frame(width: 288)
    }

    private func filterChip(title: String, active: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.caption.weight(.medium))
                .lineLimit(1)
                .frame(maxWidth: .infinity)
                .frame(height: 30)
                .foregroundStyle(active ? Color(.systemBackground) : .primary)
                .background(
                    active ? Color.primary : Color(.secondarySystemBackground),
                    in: RoundedRectangle(cornerRadius: 8, style: .continuous)
                )
        }
        .buttonStyle(.plain)
    }
}

#if DEBUG
#Preview("全部书籍档案") {
    NavigationStack {
        ArchiveBooksListView(model: .preview(), isPreview: true)
    }
}
#endif
