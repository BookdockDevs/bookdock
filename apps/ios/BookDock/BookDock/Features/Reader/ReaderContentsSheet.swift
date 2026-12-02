import SwiftUI

struct ReaderContentsSheet: View {
    enum Tab: Hashable {
        case contents, search
    }

    let bookTitle: String
    let bookFormat: String
    var coverBook: LibraryBookItem? = nil
    var server: BookDockServer? = nil
    let progressFraction: Double?
    let chapters: [ReaderControls.Chapter]
    let currentChapter: String?
    let currentChapterHref: String?
    @Binding var collapsedChapters: Set<Int>
    @Binding var chapterScrollPosition: Int?
    @Binding var tab: Tab
    @Binding var searchResultScrollPosition: String?
    @Binding var query: String
    let lastSubmittedQuery: String
    let matches: [ReaderControls.SearchMatch]
    let searching: Bool
    let searchProgress: Double?
    let searchFailed: Bool
    let searchTruncated: Bool
    let selectedMatchID: String?
    let searchHistory: [String]
    let onClearSearchHistory: () -> Void
    let onInvalidateSearch: () -> Void
    let onSearch: (String) -> Void
    let onSelectChapter: (ReaderControls.Chapter) -> Void
    let onSelectMatch: (ReaderControls.SearchMatch) -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme
    @FocusState private var searchFocused: Bool
    @State private var currentChapterVisible = true

    private var trimmedQuery: String {
        query.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var parentIndices: Set<Int> {
        Set(chapters.indices.dropLast().filter { chapters[$0 + 1].depth > chapters[$0].depth })
    }

    private var visibleChapterIndices: [Int] {
        var collapsedDepth: Int?
        return chapters.indices.filter { index in
            let depth = chapters[index].depth
            if let collapsedDepth, depth > collapsedDepth { return false }
            collapsedDepth = collapsedChapters.contains(index) ? depth : nil
            return true
        }
    }

    private var currentChapterIndex: Int? {
        if let currentChapterHref, let index = chapters.firstIndex(where: { $0.href == currentChapterHref }) {
            return index
        }
        let matching = chapters.indices.filter { chapters[$0].title == currentChapter }
        return matching.count == 1 ? matching.first : nil
    }

    private func revealCurrentChapter(_ index: Int) {
        var depth = chapters[index].depth
        for ancestor in (0..<index).reversed() where chapters[ancestor].depth < depth {
            collapsedChapters.remove(ancestor)
            depth = chapters[ancestor].depth
        }
    }

    private var progressSubtitle: String {
        var parts: [String] = []
        if let progressFraction {
            let percent = min(100, max(0, Int((progressFraction * 100).rounded())))
            parts.append(String(format: bookDockText("已读 %lld%%"), percent))
        }
        if !chapters.isEmpty {
            parts.append(String(format: bookDockText("共 %lld 章"), chapters.count))
        }
        return parts.joined(separator: " · ")
    }

    var body: some View {
        VStack(spacing: 0) {
            pinnedHeader

            Picker(bookDockText("阅读导航"), selection: $tab) {
                Text(bookDockText("目录")).tag(Tab.contents)
                Text(bookDockText("搜索")).tag(Tab.search)
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, 20)
            .padding(.bottom, 10)

            if tab == .search {
                searchBar
                    .padding(.horizontal, 20)
                    .padding(.bottom, 10)
            }

            Divider()
                .opacity(0.5)

            Group {
                if tab == .contents {
                    chaptersList
                } else if !trimmedQuery.isEmpty {
                    searchResultsList
                } else if !searchHistory.isEmpty {
                    searchHistoryList
                } else {
                    ContentUnavailableView(bookDockText("输入关键词搜索全书"), systemImage: "magnifyingglass")
                }
            }
            .scrollDismissesKeyboard(.interactively)
        }
        .background(Color(.systemBackground))
        .onChange(of: tab) { _, value in
            if value == .contents {
                searchFocused = false
            } else if trimmedQuery.isEmpty || matches.isEmpty {
                searchFocused = true
            }
        }
        .onAppear {
            if tab == .search && trimmedQuery.isEmpty && matches.isEmpty {
                searchFocused = true
            }
        }
        .onChange(of: trimmedQuery) { _, term in
            if term != lastSubmittedQuery { onInvalidateSearch() }
        }
        .task(id: tab == .search ? trimmedQuery : "") {
            let term = trimmedQuery
            guard tab == .search, !term.isEmpty, term != lastSubmittedQuery else { return }
            do {
                try await Task.sleep(for: .milliseconds(400))
                guard term == trimmedQuery, term != lastSubmittedQuery else { return }
                onSearch(term)
            } catch {
                return
            }
        }
        .presentationDetents([.large])
        .presentationDragIndicator(.hidden)
    }

    private var pinnedHeader: some View {
        let palette = MorandiPalette.palette(for: bookTitle, customID: nil)
        let coverBg = palette.background(for: colorScheme)
        let coverFg = palette.foreground(for: colorScheme)

        return HStack(alignment: .center, spacing: 14) {
            Group {
                if let coverBook {
                    BookCoverView(book: coverBook, server: server, compact: true)
                } else {
                    ZStack(alignment: .leading) {
                        coverBg
                        Rectangle()
                            .fill(coverFg.opacity(0.12))
                            .frame(width: 5)
                        VStack(alignment: .leading, spacing: 2) {
                            Spacer()
                            Text(bookFormat.uppercased())
                                .font(.system(size: 8, weight: .bold, design: .rounded))
                                .foregroundStyle(coverFg.opacity(0.75))
                                .padding(.horizontal, 7)
                                .padding(.bottom, 6)
                        }
                    }
                    .clipShape(RoundedRectangle(cornerRadius: 7, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 7, style: .continuous)
                            .strokeBorder(Color.primary.opacity(0.10), lineWidth: 0.5)
                    )
                }
            }
            .frame(width: 46, height: 64)
            .shadow(color: .black.opacity(0.10), radius: 5, y: 2)

            VStack(alignment: .leading, spacing: 4) {
                Text(bookTitle)
                    .font(.headline)
                    .foregroundStyle(.primary)
                    .lineLimit(2)

                if !progressSubtitle.isEmpty {
                    Text(progressSubtitle)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .monospacedDigit()
                }
            }

            Spacer(minLength: 8)

            if tab == .contents && !parentIndices.isEmpty {
                let allCollapsed = parentIndices.isSubset(of: collapsedChapters)
                Button {
                    withAnimation(.snappy(duration: 0.22)) {
                        collapsedChapters = allCollapsed ? [] : parentIndices
                    }
                } label: {
                    Image(systemName: allCollapsed ? "rectangle.expand.vertical" : "rectangle.compress.vertical")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.secondary)
                        .frame(width: 32, height: 32)
                        .background(Color(.tertiarySystemFill), in: Circle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(bookDockText(allCollapsed ? "展开全部" : "收起全部"))
            }

            Button {
                dismiss()
            } label: {
                Image(systemName: "xmark")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .frame(width: 32, height: 32)
                    .background(Color(.tertiarySystemFill), in: Circle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(bookDockText("关闭"))
        }
        .padding(.horizontal, 20)
        .padding(.top, 18)
        .padding(.bottom, 12)
    }

    private var searchBar: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass")
                .font(.subheadline.weight(.medium))
                .foregroundStyle(.secondary)

            TextField(bookDockText("搜索全书"), text: $query)
                .focused($searchFocused)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .submitLabel(.search)
                .onSubmit {
                    submitSearch()
                }

            if !query.isEmpty {
                Button {
                    query = ""
                    onInvalidateSearch()
                    searchFocused = true
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.subheadline)
                        .foregroundStyle(.tertiary)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(bookDockText("清空搜索"))
            }
        }
        .padding(.horizontal, 12)
        .frame(height: 38)
        .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 11, style: .continuous))
    }

    private var searchHistoryList: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                HStack {
                    Text(bookDockText("最近搜索"))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.secondary)
                    Spacer()
                    Button(bookDockText("清空")) {
                        onClearSearchHistory()
                    }
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                }

                DetailFlowLayout(spacing: 8, alignment: .leading) {
                    ForEach(searchHistory, id: \.self) { term in
                        Button {
                            query = term
                            searchFocused = false
                            onSearch(term)
                        } label: {
                            HStack(spacing: 5) {
                                Image(systemName: "clock")
                                    .font(.caption2)
                                    .foregroundStyle(.tertiary)
                                Text(term)
                                    .font(.subheadline)
                                    .foregroundStyle(.primary)
                            }
                            .padding(.horizontal, 12)
                            .padding(.vertical, 7)
                            .background(Color(.secondarySystemBackground), in: Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 16)
        }
    }

    private var chaptersList: some View {
        let parents = parentIndices
        let hasAnyParents = !parents.isEmpty
        let currentIndex = currentChapterIndex
        let visibleIndices = visibleChapterIndices
        return ScrollViewReader { proxy in
            ZStack(alignment: .bottom) {
                if chapters.isEmpty {
                    ContentUnavailableView(bookDockText("暂无目录"), systemImage: "list.bullet")
                } else {
                    ScrollView {
                        LazyVStack(spacing: 2) {
                            ForEach(Array(visibleIndices.enumerated()), id: \.element) { position, index in
                                let isCurrent = index == currentIndex
                                let nextIsCurrent = position + 1 < visibleIndices.count && visibleIndices[position + 1] == currentIndex
                                chapterRow(
                                    index,
                                    current: isCurrent,
                                    isParent: parents.contains(index),
                                    reserveChevronSlot: hasAnyParents
                                )
                                .id(index)
                                .onAppear {
                                    if isCurrent { currentChapterVisible = true }
                                }
                                .onDisappear {
                                    if isCurrent { currentChapterVisible = false }
                                }

                                if !isCurrent && !nextIsCurrent && position < visibleIndices.count - 1 {
                                    let indent = CGFloat(min(chapters[index].depth, 4)) * 16
                                    Divider()
                                        .opacity(0.45)
                                        .padding(.leading, 20 + indent + (hasAnyParents ? 26 : 0))
                                        .padding(.trailing, 20)
                                }
                            }
                        }
                        .padding(.vertical, 8)
                        .padding(.bottom, currentIndex != nil && !currentChapterVisible ? 64 : 12)
                        .scrollTargetLayout()
                    }
                    .scrollPosition(id: $chapterScrollPosition)
                }

                if let currentIndex, !currentChapterVisible {
                    Button {
                        withAnimation(.snappy(duration: 0.24)) {
                            revealCurrentChapter(currentIndex)
                            chapterScrollPosition = currentIndex
                        }
                        Task { @MainActor in
                            await Task.yield()
                            withAnimation(.snappy(duration: 0.24)) {
                                proxy.scrollTo(currentIndex, anchor: .center)
                            }
                        }
                    } label: {
                        Label(bookDockText("回到当前章"), systemImage: "scope")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.primary)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 9)
                            .background(.regularMaterial, in: Capsule())
                            .overlay(
                                Capsule()
                                    .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
                            )
                            .shadow(color: .black.opacity(0.10), radius: 8, y: 3)
                    }
                    .buttonStyle(.plain)
                    .padding(.bottom, 16)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                }
            }
            .animation(.snappy(duration: 0.2), value: currentChapterVisible)
            .onAppear {
                if chapterScrollPosition == nil, let initial = currentIndex ?? chapters.indices.first {
                    collapsedChapters = parents
                    revealCurrentChapter(initial)
                    chapterScrollPosition = initial
                }
            }
        }
    }

    private func chapterRow(_ index: Int, current: Bool, isParent: Bool, reserveChevronSlot: Bool) -> some View {
        let chapter = chapters[index]
        let collapsed = collapsedChapters.contains(index)
        let indent = CGFloat(min(chapter.depth, 4)) * 16
        let titleFont: Font = current
            ? .subheadline.weight(.semibold)
            : (chapter.depth == 0 ? .subheadline.weight(.medium) : .subheadline)
        let titleColor: Color = current
            ? .accentColor
            : (chapter.depth <= 1 ? .primary : .primary.opacity(0.84))

        return HStack(spacing: 4) {
            if reserveChevronSlot {
                if isParent {
                    Button {
                        toggleChapter(index)
                    } label: {
                        Image(systemName: collapsed ? "chevron.right" : "chevron.down")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.secondary)
                            .frame(width: 24, height: 40)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(bookDockText(collapsed ? "展开章节" : "收起章节"))
                } else {
                    Color.clear
                        .frame(width: 24, height: 1)
                }
            }

            Button {
                if chapter.href.isEmpty {
                    toggleChapter(index)
                } else {
                    dismiss()
                    onSelectChapter(chapter)
                }
            } label: {
                HStack(spacing: 8) {
                    Text(chapter.title)
                        .font(titleFont)
                        .foregroundStyle(titleColor)
                        .multilineTextAlignment(.leading)
                    Spacer(minLength: 8)
                    if current {
                        Image(systemName: "checkmark")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(.tint)
                    }
                }
                .padding(.vertical, 10)
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityAddTraits(current ? .isSelected : [])
        }
        .padding(.leading, 14 + indent)
        .padding(.trailing, 14)
        .background(
            current ? Color.accentColor.opacity(0.10) : .clear,
            in: RoundedRectangle(cornerRadius: 10, style: .continuous)
        )
        .padding(.horizontal, 8)
    }

    private func toggleChapter(_ index: Int) {
        withAnimation(.snappy(duration: 0.22)) {
            if collapsedChapters.contains(index) { collapsedChapters.remove(index) }
            else { collapsedChapters.insert(index) }
        }
    }

    private var searchResultsList: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                if searching {
                    HStack(spacing: 10) {
                        if let searchProgress {
                            ProgressView(value: searchProgress) {
                                Text(bookDockText("正在搜索…"))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        } else {
                            ProgressView()
                                .controlSize(.small)
                            Text(bookDockText("正在搜索…"))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .padding(.horizontal, 20)
                    .padding(.vertical, 10)
                }

                if searchFailed {
                    HStack(spacing: 8) {
                        Label(bookDockText(matches.isEmpty ? "搜索失败" : "仅显示部分搜索结果"), systemImage: "exclamationmark.triangle")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        Spacer()
                        Button(bookDockText("重试")) { submitSearch() }
                            .font(.caption.weight(.medium))
                    }
                    .padding(.horizontal, 20)
                    .padding(.vertical, 8)
                } else if !matches.isEmpty {
                    HStack {
                        Text(searchTruncated
                             ? String(format: bookDockText("仅显示前 %lld 条结果"), matches.count)
                             : String(format: bookDockText("共 %lld 条结果"), matches.count))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        Spacer()
                    }
                    .padding(.horizontal, 20)
                    .padding(.top, 10)
                    .padding(.bottom, 4)
                } else if !searching && lastSubmittedQuery == trimmedQuery {
                    ContentUnavailableView(bookDockText("未找到匹配"), systemImage: "magnifyingglass")
                        .padding(.top, 32)
                }

                ForEach(Array(matches.enumerated()), id: \.element.id) { index, match in
                    let isSelected = match.id == selectedMatchID
                    Button {
                        dismiss()
                        onSelectMatch(match)
                    } label: {
                        HStack(alignment: .top, spacing: 10) {
                            VStack(alignment: .leading, spacing: 5) {
                                if let title = match.title, !title.isEmpty {
                                    Text(title)
                                        .font(.caption.weight(.medium))
                                        .foregroundStyle(isSelected ? Color.accentColor : .secondary)
                                        .lineLimit(1)
                                }
                                (Text(match.pre) + Text(match.match).bold().foregroundColor(.accentColor) + Text(match.post))
                                    .font(.subheadline)
                                    .foregroundStyle(.primary)
                                    .lineLimit(3)
                                    .multilineTextAlignment(.leading)
                            }
                            Spacer(minLength: 0)
                            if isSelected {
                                Image(systemName: "checkmark")
                                    .font(.caption.weight(.bold))
                                    .foregroundStyle(.tint)
                                    .padding(.top, 2)
                            }
                        }
                        .padding(.horizontal, 12)
                        .padding(.vertical, 10)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(
                            isSelected ? Color.accentColor.opacity(0.08) : .clear,
                            in: RoundedRectangle(cornerRadius: 10, style: .continuous)
                        )
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .padding(.horizontal, 8)
                    .accessibilityAddTraits(isSelected ? .isSelected : [])
                    .id(match.id)

                    if index < matches.count - 1 {
                        Divider()
                            .opacity(0.45)
                            .padding(.horizontal, 20)
                    }
                }
            }
            .scrollTargetLayout()
            .padding(.bottom, 16)
        }
        .scrollPosition(id: Binding(
            get: { searchResultScrollPosition },
            set: { if let position = $0 { searchResultScrollPosition = position } }
        ))
        .onAppear {
            if searchResultScrollPosition == nil { searchResultScrollPosition = selectedMatchID }
        }
    }

    private func submitSearch() {
        let trimmed = trimmedQuery
        guard !trimmed.isEmpty else { return }
        searchFocused = false
        onSearch(trimmed)
    }
}

#if DEBUG
#Preview("目录与搜索") {
    @Previewable @State var tab = ReaderContentsSheet.Tab.contents
    @Previewable @State var searchResultScrollPosition: String?
    @Previewable @State var query = "生物"

    Color(red: 0.96, green: 0.96, blue: 0.96)
        .ignoresSafeArea()
        .sheet(isPresented: .constant(true)) {
            ReaderContentsSheet(
                bookTitle: "未来简史",
                bookFormat: "epub",
                progressFraction: 0.18,
                chapters: [
                    .init(title: "封面", href: "#cover", depth: 0),
                    .init(title: "扉页", href: "#title", depth: 0),
                    .init(title: "第一部分 智人征服世界", href: "#p1", depth: 0),
                    .init(title: "第一章 人类的新议题", href: "#ch1", depth: 1),
                    .init(title: "生物贫困线", href: "#ch1-1", depth: 2),
                    .init(title: "看不见的舰队", href: "#ch1-2", depth: 2),
                    .init(title: "打破弱肉强食的“丛林法则”", href: "#ch1-3", depth: 2),
                    .init(title: "死亡的末日", href: "#ch1-4", depth: 2),
                ],
                currentChapter: "生物贫困线",
                currentChapterHref: "#ch1-1",
                collapsedChapters: .constant([]),
                chapterScrollPosition: .constant(nil),
                tab: $tab,
                searchResultScrollPosition: $searchResultScrollPosition,
                query: $query,
                lastSubmittedQuery: "生物",
                matches: [.init(cfi: "preview", title: "生物贫困线", pre: "不同的", match: "生物", post: "会以不同的方式适应环境。")],
                searching: false,
                searchProgress: nil,
                searchFailed: false,
                searchTruncated: false,
                selectedMatchID: nil,
                searchHistory: [],
                onClearSearchHistory: {},
                onInvalidateSearch: {},
                onSearch: { _ in },
                onSelectChapter: { _ in },
                onSelectMatch: { _ in }
            )
        }
}
#endif
