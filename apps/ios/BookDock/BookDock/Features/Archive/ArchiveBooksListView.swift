import SwiftUI

struct ArchiveBooksListView: View {
    @Bindable var model: AppModel
    var isPreview = false

    enum FilterType: String, CaseIterable, Identifiable {
        case all, highlight, idea, bookmark
        var id: String { rawValue }
        var label: String {
            switch self {
            case .all: return bookDockText("全部")
            case .highlight: return bookDockText("划线")
            case .idea: return bookDockText("想法")
            case .bookmark: return bookDockText("书签")
            }
        }
    }

    enum SortMode: String, CaseIterable, Identifiable {
        case recent, duration, notes, title
        var id: String { rawValue }
        var label: String {
            switch self {
            case .recent: return bookDockText("最近活跃")
            case .duration: return bookDockText("阅读时长")
            case .notes: return bookDockText("笔记最多")
            case .title: return bookDockText("书名")
            }
        }
    }

    @State private var searchText = ""
    @State private var filterType: FilterType = .all
    @State private var sortMode: SortMode = .recent

    private var filteredEntries: [ArchiveBookEntry] {
        let query = searchText.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let filtered = model.archiveBooks.filter { entry in
            switch filterType {
            case .all: break
            case .highlight: if entry.highlights == 0 { return false }
            case .idea: if entry.ideas == 0 { return false }
            case .bookmark: if entry.bookmarks == 0 { return false }
            }
            if !query.isEmpty {
                let matchTitle = entry.title.lowercased().contains(query)
                let matchAuthor = (entry.author ?? "").lowercased().contains(query)
                if !matchTitle && !matchAuthor { return false }
            }
            return true
        }
        return filtered.sorted { lhs, rhs in
            switch sortMode {
            case .recent:
                return (lhs.lastActivityAt ?? 0, lhs.durationSeconds, lhs.id) > (rhs.lastActivityAt ?? 0, rhs.durationSeconds, rhs.id)
            case .duration:
                return (lhs.durationSeconds, lhs.lastActivityAt ?? 0, lhs.id) > (rhs.durationSeconds, rhs.lastActivityAt ?? 0, rhs.id)
            case .notes:
                return (lhs.totalNotes, lhs.durationSeconds, lhs.id) > (rhs.totalNotes, rhs.durationSeconds, rhs.id)
            case .title:
                return lhs.title.localizedStandardCompare(rhs.title) == .orderedAscending
            }
        }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(FilterType.allCases) { type in
                            Button {
                                filterType = type
                            } label: {
                                Text(type.label)
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(filterType == type ? Color(.systemBackground) : .secondary)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 6)
                                    .background(
                                        filterType == type ? Color.primary : Color(.secondarySystemBackground),
                                        in: Capsule()
                                    )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                .padding(.horizontal, -20)
                .contentMargins(.horizontal, 20, for: .scrollContent)

                if filteredEntries.isEmpty {
                    ContentUnavailableView {
                        Label(bookDockText("未找到匹配的档案"), systemImage: "text.book.closed")
                    } description: {
                        Text(bookDockText("可尝试切换筛选条件或调整搜索词。"))
                    }
                    .padding(.top, 40)
                } else {
                    LazyVStack(spacing: 0) {
                        ForEach(Array(filteredEntries.enumerated()), id: \.element.id) { index, entry in
                            NavigationLink {
                                BookArchiveView(model: model, entry: entry, allowOpenDetail: true, isPreview: isPreview)
                            } label: {
                                ArchiveBookRowView(entry: entry, server: model.server)
                            }
                            .buttonStyle(.plain)

                            if index < filteredEntries.count - 1 {
                                Divider()
                                    .padding(.leading, 62)
                            }
                        }
                    }
                }
            }
            .padding(.horizontal, 20)
            .padding(.top, 8)
            .padding(.bottom, 32)
        }
        .background(Color(.systemBackground))
        .searchable(text: $searchText, prompt: bookDockText("搜索书名或作者"))
        .navigationTitle(bookDockText("全部书籍档案"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Menu {
                    ForEach(SortMode.allCases) { mode in
                        Button {
                            sortMode = mode
                        } label: {
                            if sortMode == mode {
                                Label(mode.label, systemImage: "checkmark")
                            } else {
                                Text(mode.label)
                            }
                        }
                    }
                } label: {
                    Image(systemName: "arrow.up.arrow.down")
                }
                .accessibilityLabel(bookDockText("排序"))
            }
        }
        .tint(.primary)
    }
}

#if DEBUG
#Preview("全部书籍档案") {
    NavigationStack {
        ArchiveBooksListView(model: .preview(), isPreview: true)
    }
}
#endif
