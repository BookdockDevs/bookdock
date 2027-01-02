import SwiftUI
import UIKit

private final class TocScrollOffsetBox {
    var y: CGFloat = 0
}

private final class TocVisibleRows {
    // Saving the scroll anchor needs these indices, but scrolling should not invalidate the sheet.
    var indices: Set<Int> = []
}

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
    @Binding var chapterScrollOffset: CGFloat?
    @Binding var lastPositionedChapterIndex: Int?
    @Binding var reversedOrder: Bool
    @Binding var tab: Tab
    @Binding var searchResultScrollPosition: String?
    @Binding var searchResultScrollOffset: CGFloat?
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
    let onDeleteSearchHistoryItem: (String) -> Void
    let onInvalidateSearch: () -> Void
    let onSearch: (String) -> Void
    let onSelectChapter: (ReaderControls.Chapter) -> Void
    let onSelectMatch: (ReaderControls.SearchMatch) -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme
    @FocusState private var searchFocused: Bool

    @State private var visibleRows = TocVisibleRows()
    @State private var isCurrentChapterVisible = false
    @State private var tocPlaced = false
    @State private var flashingChapterIndex: Int?
    @State private var flashTask: Task<Void, Never>?
    @State private var locateHapticTrigger = 0
    @State private var bottomBarHidden = false
    @State private var collapsedSearchChapters: Set<String> = []
    @State private var locateRequest = 0
    @State private var restoreOffsetRequest: CGFloat?
    @State private var scrollOffsetBox = TocScrollOffsetBox()
    @State private var visibleSearchMatchIndices: Set<Int> = []
    @State private var restoreSearchOffsetRequest: CGFloat?
    @State private var searchScrollOffsetBox = TocScrollOffsetBox()

    // MARK: - TOC Tree & Derived State

    private struct TocMetrics {
        let parentIndices: Set<Int>
        let descendantCounts: [Int: Int]
    }

    private struct SearchMatchItem: Identifiable {
        let globalIndex: Int
        let match: ReaderControls.SearchMatch
        var id: String { match.id }
    }

    private struct SearchChapterGroup: Identifiable {
        let id: String
        let chapterTitle: String?
        let items: [SearchMatchItem]
    }

    private var trimmedQuery: String {
        query.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var isSearchStale: Bool {
        !trimmedQuery.isEmpty && trimmedQuery != lastSubmittedQuery
    }

    private var tocMetrics: TocMetrics {
        var parents: Set<Int> = []
        var counts: [Int: Int] = [:]
        var stack: [(index: Int, depth: Int)] = []

        for index in chapters.indices {
            let depth = chapters[index].depth
            while let last = stack.last, last.depth >= depth {
                let count = index - last.index - 1
                if count > 0 {
                    parents.insert(last.index)
                    counts[last.index] = count
                }
                stack.removeLast()
            }
            stack.append((index, depth))
        }
        let total = chapters.count
        for entry in stack {
            let count = total - entry.index - 1
            if count > 0 {
                parents.insert(entry.index)
                counts[entry.index] = count
            }
        }
        return TocMetrics(parentIndices: parents, descendantCounts: counts)
    }

    private var currentChapterIndex: Int? {
        if let currentChapterHref, let index = chapters.firstIndex(where: { $0.href == currentChapterHref }) {
            return index
        }
        let matching = chapters.indices.filter { chapters[$0].title == currentChapter }
        return matching.count == 1 ? matching.first : nil
    }

    private func displayChapterIndices() -> [Int] {
        var collapsedDepth: Int?
        var visible: [Int] = []
        visible.reserveCapacity(chapters.count)
        for index in chapters.indices {
            let depth = chapters[index].depth
            if let collapsedDepth, depth > collapsedDepth { continue }
            collapsedDepth = collapsedChapters.contains(index) ? depth : nil
            visible.append(index)
        }

        guard reversedOrder else { return visible }
        return reversePreservingHierarchy(visible)
    }

    private func reversePreservingHierarchy(_ indices: [Int]) -> [Int] {
        guard indices.count > 1 else { return indices }
        var siblingGroups: [[Int]] = []
        var pos = 0
        while pos < indices.count {
            let rootIndex = indices[pos]
            let rootDepth = chapters[rootIndex].depth
            var end = pos + 1
            while end < indices.count && chapters[indices[end]].depth > rootDepth {
                end += 1
            }
            if end > pos + 1 {
                let children = Array(indices[(pos + 1)..<end])
                siblingGroups.append([rootIndex] + reversePreservingHierarchy(children))
            } else {
                siblingGroups.append([rootIndex])
            }
            pos = end
        }
        return siblingGroups.reversed().flatMap { $0 }
    }

    private var groupedMatches: [SearchChapterGroup] {
        var groups: [SearchChapterGroup] = []
        var titleOccurrences: [String: Int] = [:]

        for (offset, match) in matches.enumerated() {
            let normalizedTitle = match.title?.trimmingCharacters(in: .whitespacesAndNewlines)
            let chapterTitle = (normalizedTitle?.isEmpty == false) ? normalizedTitle : nil
            let item = SearchMatchItem(globalIndex: offset, match: match)

            if let last = groups.last, last.chapterTitle == chapterTitle {
                let updated = SearchChapterGroup(
                    id: last.id,
                    chapterTitle: last.chapterTitle,
                    items: last.items + [item]
                )
                groups[groups.count - 1] = updated
            } else {
                let baseKey = chapterTitle ?? "__untitled__"
                let occurrence = titleOccurrences[baseKey, default: 0]
                titleOccurrences[baseKey] = occurrence + 1
                let groupID = occurrence == 0 ? baseKey : "\(baseKey)#\(occurrence)"
                groups.append(SearchChapterGroup(id: groupID, chapterTitle: chapterTitle, items: [item]))
            }
        }
        return groups
    }

    private var namedSearchGroupIDs: [String] {
        groupedMatches.compactMap { $0.chapterTitle != nil ? $0.id : nil }
    }

    private var allSearchGroupsCollapsed: Bool {
        let ids = namedSearchGroupIDs
        return !ids.isEmpty && ids.allSatisfy { collapsedSearchChapters.contains($0) }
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

    private func revealCurrentChapter(_ index: Int) {
        guard chapters.indices.contains(index) else { return }
        var depth = chapters[index].depth
        for ancestor in (0..<index).reversed() where chapters[ancestor].depth < depth {
            collapsedChapters.remove(ancestor)
            depth = chapters[ancestor].depth
        }
    }

    // MARK: - Body

    var body: some View {
        let metrics = tab == .contents ? tocMetrics : nil
        let currentIndex = tab == .contents ? currentChapterIndex : nil
        let background = readerPanelBackground(for: colorScheme, grouped: false)
        VStack(spacing: 0) {
            if tab == .contents {
                pinnedCoverHeader
                    .transition(.move(edge: .top).combined(with: .opacity))
            } else {
                searchTopHeader
                    .transition(.move(edge: .top).combined(with: .opacity))
            }

            Divider()
                .opacity(0.45)

            Group {
                if let metrics {
                    chaptersList(metrics: metrics, currentIndex: currentIndex)
                } else if !trimmedQuery.isEmpty {
                    searchResultsList
                } else {
                    searchIdleContent
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .scrollDismissesKeyboard(.interactively)
        }
        .background(background)
        .overlay(alignment: .bottom) {
            if let metrics {
                tocBottomBar(parents: metrics.parentIndices, currentIndex: currentIndex)
                    .offset(y: bottomBarHidden ? 96 : 0)
                    .opacity(bottomBarHidden ? 0 : 1)
                    .allowsHitTesting(!bottomBarHidden)
                    .animation(.snappy(duration: 0.24), value: bottomBarHidden)
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if tab == .search {
                searchBottomBar
                    .transition(.move(edge: .bottom).combined(with: .opacity))
            }
        }
        .animation(.snappy(duration: 0.24), value: tab)
        .onChange(of: tab) { _, value in
            if value == .contents {
                searchFocused = false
                bottomBarHidden = false
            } else {
                bottomBarHidden = false
                if trimmedQuery.isEmpty || matches.isEmpty {
                    searchFocused = true
                }
            }
        }
        .onAppear {
            if tab == .search && (trimmedQuery.isEmpty || matches.isEmpty) {
                searchFocused = true
            }
        }
        .onDisappear {
            flashTask?.cancel()
        }
        .onChange(of: trimmedQuery) { _, term in
            if term.isEmpty {
                collapsedSearchChapters = []
                onInvalidateSearch()
            }
        }
        .sensoryFeedback(.selection, trigger: locateHapticTrigger)
        .presentationBackground(background)
        .presentationDetents([.large])
        .presentationDragIndicator(.hidden)
    }

    // MARK: - Headers

    private var pinnedCoverHeader: some View {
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
            .frame(width: 44, height: 60)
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
        .padding(.bottom, 14)
    }

    private var searchTopHeader: some View {
        let groups = groupedMatches
        let namedCount = namedSearchGroupIDs.count

        return VStack(spacing: 0) {
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(bookDockText("全书搜索"))
                        .font(.headline)
                        .foregroundStyle(.primary)

                    if let summary = searchSummaryText(groupCount: groups.count) {
                        HStack(spacing: 6) {
                            Text(summary)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .monospacedDigit()
                            if searching, let searchProgress, searchProgress < 1 {
                                Text("\(Int((searchProgress * 100).rounded()))%")
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(.secondary)
                                    .monospacedDigit()
                            }
                        }
                    }
                }

                Spacer(minLength: 8)

                if !trimmedQuery.isEmpty && namedCount > 1 {
                    Button {
                        withAnimation(.snappy(duration: 0.22)) {
                            if allSearchGroupsCollapsed {
                                collapsedSearchChapters = []
                            } else {
                                collapsedSearchChapters = Set(namedSearchGroupIDs)
                            }
                        }
                    } label: {
                        Image(systemName: allSearchGroupsCollapsed ? "rectangle.expand.vertical" : "rectangle.compress.vertical")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.secondary)
                            .frame(width: 32, height: 32)
                            .background(Color(.tertiarySystemFill), in: Circle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(bookDockText(allSearchGroupsCollapsed ? "展开全部" : "收起全部"))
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
            .padding(.top, 16)
            .padding(.bottom, 12)

            if searching {
                searchProgressStrip
            }
        }
    }

    private func searchSummaryText(groupCount: Int) -> String? {
        if trimmedQuery.isEmpty {
            return bookTitle
        }
        if isSearchStale {
            return matches.isEmpty ? bookTitle : bookDockText("按键盘搜索键开始搜索")
        }
        if searchFailed {
            return matches.isEmpty
                ? bookDockText("搜索失败")
                : String(format: bookDockText("已找到 %lld 条（部分结果）"), matches.count)
        }
        if !matches.isEmpty {
            let base = searchTruncated
                ? String(format: bookDockText("仅显示前 %lld 条结果"), matches.count)
                : String(format: bookDockText("共 %lld 条结果"), matches.count)
            if groupCount > 1 {
                return base + " · " + String(format: bookDockText("%lld 章"), groupCount)
            }
            return base
        }
        if searching {
            return bookDockText("正在搜索…")
        }
        if lastSubmittedQuery == trimmedQuery {
            return bookDockText("未找到匹配")
        }
        return bookTitle
    }

    private var searchProgressStrip: some View {
        GeometryReader { proxy in
            ZStack(alignment: .leading) {
                Color.primary.opacity(0.06)
                if let searchProgress, searchProgress > 0 {
                    Color.primary.opacity(0.45)
                        .frame(width: proxy.size.width * min(1, searchProgress))
                        .animation(.easeOut(duration: 0.16), value: searchProgress)
                }
            }
        }
        .frame(height: 2)
    }

    // MARK: - Bottom Liquid Glass Floating Bar

    private func tocBottomBar(parents: Set<Int>, currentIndex: Int?) -> some View {
        let allCollapsed = !parents.isEmpty && parents.isSubset(of: collapsedChapters)
        let showLocate = tocPlaced && currentIndex != nil && !isCurrentChapterVisible

        return HStack(spacing: 10) {
            Button {
                tab = .search
            } label: {
                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.secondary)
                    if !trimmedQuery.isEmpty {
                        Text(trimmedQuery)
                            .font(.subheadline)
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                        if !matches.isEmpty {
                            Text("\(matches.count)")
                                .font(.caption.weight(.medium))
                                .foregroundStyle(.secondary)
                                .monospacedDigit()
                                .padding(.horizontal, 6)
                                .padding(.vertical, 2)
                                .background(Color.primary.opacity(0.08), in: Capsule())
                        }
                    } else {
                        Text(bookDockText("搜索全书"))
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 0)
                }
                .padding(.horizontal, 14)
                .frame(height: 44)
                .contentShape(Capsule())
            }
            .buttonStyle(.plain)
            .readerGlass(in: Capsule())
            .accessibilityLabel(bookDockText("搜索全书"))

            HStack(spacing: 2) {
                if showLocate {
                    Button {
                        locateCurrentChapter()
                    } label: {
                        Image(systemName: "scope")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.primary)
                            .frame(width: 40, height: 44)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(bookDockText("定位当前章"))
                    .transition(.scale(scale: 0.7).combined(with: .opacity))
                }

                if chapters.count > 1 {
                    Button {
                        withAnimation(.snappy(duration: 0.22)) {
                            reversedOrder.toggle()
                        }
                    } label: {
                        Image(systemName: "arrow.up.arrow.down")
                            .font(.subheadline.weight(reversedOrder ? .semibold : .medium))
                            .foregroundStyle(.primary)
                            .frame(width: 36, height: 36)
                            .background(
                                reversedOrder ? Color.primary.opacity(0.10) : .clear,
                                in: Circle()
                            )
                            .frame(width: 40, height: 44)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(bookDockText(reversedOrder ? "正序排列" : "倒序排列"))
                    .accessibilityAddTraits(reversedOrder ? .isSelected : [])
                }

                if !parents.isEmpty {
                    Button {
                        withAnimation(.snappy(duration: 0.22)) {
                            collapsedChapters = allCollapsed ? [] : parents
                        }
                    } label: {
                        Image(systemName: allCollapsed ? "rectangle.expand.vertical" : "rectangle.compress.vertical")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.primary)
                            .frame(width: 40, height: 44)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(bookDockText(allCollapsed ? "展开全部" : "收起全部"))
                }
            }
            .padding(.horizontal, 4)
            .readerGlass(in: Capsule())
            .animation(.snappy(duration: 0.2), value: showLocate)
        }
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .padding(.bottom, 10)
    }

    private var searchBottomBar: some View {
        HStack(spacing: 10) {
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
                        collapsedSearchChapters = []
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
            .padding(.horizontal, 14)
            .frame(height: 44)
            .readerGlass(in: Capsule())

            Button {
                searchFocused = false
                tab = .contents
            } label: {
                Text(bookDockText("取消"))
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.primary)
                    .padding(.horizontal, 14)
                    .frame(height: 44)
                    .contentShape(Capsule())
            }
            .buttonStyle(.plain)
            .readerGlass(in: Capsule())
        }
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .padding(.bottom, 10)
    }

    // MARK: - TOC List

    private func chaptersList(metrics: TocMetrics, currentIndex: Int?) -> some View {
        let parents = metrics.parentIndices
        let counts = metrics.descendantCounts
        let indices = displayChapterIndices()
        let lastIndex = indices.last
        let precedingIndex = currentIndex.flatMap { index in
            indices.firstIndex(of: index).flatMap { position in
                position > 0 ? indices[position - 1] : nil
            }
        }

        return ScrollViewReader { proxy in
            Group {
                if chapters.isEmpty {
                    ContentUnavailableView(bookDockText("暂无目录"), systemImage: "list.bullet")
                } else {
                    ScrollView {
                        LazyVStack(spacing: 2) {
                            ForEach(indices, id: \.self) { index in
                                let isParent = parents.contains(index)

                                VStack(spacing: 2) {
                                    chapterRow(
                                        index,
                                        currentIndex: currentIndex,
                                        isParent: isParent,
                                        childCount: counts[index]
                                    )
                                    .onAppear {
                                        visibleRows.indices.insert(index)
                                        if index == currentIndex { isCurrentChapterVisible = true }
                                    }
                                    .onDisappear {
                                        visibleRows.indices.remove(index)
                                        if index == currentIndex { isCurrentChapterVisible = false }
                                    }

                                    if index != currentIndex && index != precedingIndex && index != lastIndex {
                                        let indent = CGFloat(min(chapters[index].depth, 4)) * 16
                                        Divider()
                                            .opacity(0.4)
                                            .padding(.leading, 20 + indent + (isParent ? 24 : 0))
                                            .padding(.trailing, 20)
                                    }
                                }
                            }
                        }
                        .padding(.top, 6)
                        .padding(.bottom, 76)
                    }
                    .modifier(
                        TocScrollTrackingModifier(
                            isHidden: $bottomBarHidden,
                            offsetBox: scrollOffsetBox,
                            restoreOffset: $restoreOffsetRequest
                        )
                    )
                }
            }
            .onAppear {
                performInitialTocPositioning(proxy: proxy, currentIndex: currentIndex, parents: parents)
            }
            .onChange(of: currentIndex, initial: true) { _, index in
                isCurrentChapterVisible = index.map { visibleRows.indices.contains($0) } ?? false
            }
            .onDisappear {
                saveTocScrollPosition()
            }
            .onChange(of: locateRequest) { _, _ in
                guard let currentIndex else { return }
                Task { @MainActor in
                    await Task.yield()
                    withAnimation(.snappy(duration: 0.28)) {
                        proxy.scrollTo(currentIndex, anchor: UnitPoint(x: 0.5, y: 0.25))
                    }
                    triggerChapterFlash(currentIndex)
                }
            }
            .onChange(of: reversedOrder) { _, _ in
                chapterScrollOffset = nil
                chapterScrollPosition = nil
                bottomBarHidden = false
                guard let first = indices.first else { return }
                Task { @MainActor in
                    await Task.yield()
                    withAnimation(.snappy(duration: 0.24)) {
                        proxy.scrollTo(first, anchor: .top)
                    }
                }
            }
        }
    }

    private func chapterRow(
        _ index: Int,
        currentIndex: Int?,
        isParent: Bool,
        childCount: Int?
    ) -> some View {
        let chapter = chapters[index]
        let current = index == currentIndex
        let isFlashing = flashingChapterIndex == index
        let collapsed = collapsedChapters.contains(index)
        let indent = CGFloat(min(chapter.depth, 4)) * 16

        let titleFont: Font = current || isParent
            ? .subheadline.weight(.semibold)
            : .subheadline

        let titleColor: Color = {
            if current || isParent || chapter.depth <= 1 { return .primary }
            return .primary.opacity(0.86)
        }()

        return HStack(spacing: 4) {
            if isParent {
                Button {
                    toggleChapter(index)
                } label: {
                    Image(systemName: "chevron.right")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .rotationEffect(.degrees(collapsed ? 0 : 90))
                        .animation(.snappy(duration: 0.2), value: collapsed)
                        .frame(width: 24, height: 40)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(bookDockText(collapsed ? "展开章节" : "收起章节"))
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
                        .lineLimit(2)

                    Spacer(minLength: 8)

                    if let childCount, isParent {
                        Text(String(format: bookDockText("%lld 章"), childCount))
                            .font(.caption)
                            .foregroundStyle(.tertiary)
                            .monospacedDigit()
                    }
                }
                // Single-line rows still get 44pt from minHeight; tighter padding only
                // compacts two-line titles so long chapter names remain scannable.
                .padding(.vertical, 6)
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityAddTraits(current ? .isSelected : [])
        }
        .padding(.leading, 12 + indent)
        .padding(.trailing, 14)
        .background(alignment: .leading) {
            if current {
                ZStack(alignment: .leading) {
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .fill(Color.primary.opacity(isFlashing ? 0.13 : 0.065))
                    Capsule()
                        .fill(Color.primary.opacity(0.75))
                        .frame(width: 3, height: 20)
                        .padding(.leading, 4)
                }
                .animation(.easeInOut(duration: 0.28), value: isFlashing)
            }
        }
        .padding(.horizontal, 8)
    }

    private func performInitialTocPositioning(
        proxy: ScrollViewProxy,
        currentIndex: Int?,
        parents: Set<Int>
    ) {
        guard !chapters.isEmpty else {
            tocPlaced = true
            return
        }

        let isFirstOpen = lastPositionedChapterIndex == nil
        let chapterChanged = lastPositionedChapterIndex != currentIndex

        if isFirstOpen || chapterChanged {
            if isFirstOpen {
                collapsedChapters = parents
                if let currentIndex {
                    revealCurrentChapter(currentIndex)
                } else if let firstParent = parents.min() {
                    collapsedChapters.remove(firstParent)
                }
            } else if let currentIndex {
                revealCurrentChapter(currentIndex)
            }

            let target = currentIndex ?? chapters.indices.first
            lastPositionedChapterIndex = currentIndex
            chapterScrollPosition = nil
            chapterScrollOffset = nil
            if let target {
                Task { @MainActor in
                    await Task.yield()
                    proxy.scrollTo(target, anchor: UnitPoint(x: 0.5, y: 0.25))
                    tocPlaced = true
                }
            } else {
                tocPlaced = true
            }
        } else {
            if #available(iOS 18.0, *), let savedOffset = chapterScrollOffset {
                Task { @MainActor in
                    await Task.yield()
                    restoreOffsetRequest = savedOffset
                    tocPlaced = true
                }
            } else if let saved = chapterScrollPosition {
                Task { @MainActor in
                    await Task.yield()
                    proxy.scrollTo(saved, anchor: .top)
                    tocPlaced = true
                }
            } else if let target = currentIndex ?? chapters.indices.first {
                Task { @MainActor in
                    await Task.yield()
                    proxy.scrollTo(target, anchor: UnitPoint(x: 0.5, y: 0.25))
                    tocPlaced = true
                }
            } else {
                tocPlaced = true
            }
        }
    }

    private func saveTocScrollPosition() {
        guard tocPlaced else { return }
        if #available(iOS 18.0, *) {
            chapterScrollOffset = max(0, scrollOffsetBox.y)
        }
        chapterScrollPosition = reversedOrder ? visibleRows.indices.max() : visibleRows.indices.min()
    }

    private func locateCurrentChapter() {
        guard let currentIndex = currentChapterIndex else { return }
        locateHapticTrigger += 1
        withAnimation(.snappy(duration: 0.24)) {
            revealCurrentChapter(currentIndex)
        }
        locateRequest += 1
    }

    private func triggerChapterFlash(_ index: Int) {
        flashTask?.cancel()
        flashingChapterIndex = index
        flashTask = Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(950))
            guard !Task.isCancelled else { return }
            withAnimation(.easeOut(duration: 0.25)) {
                flashingChapterIndex = nil
            }
        }
    }

    private func toggleChapter(_ index: Int) {
        withAnimation(.snappy(duration: 0.22)) {
            if collapsedChapters.contains(index) {
                collapsedChapters.remove(index)
            } else {
                collapsedChapters.insert(index)
            }
        }
    }

    // MARK: - Search Idle & History

    private var searchIdleContent: some View {
        Group {
            if !searchHistory.isEmpty {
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
                                HStack(spacing: 4) {
                                    Button {
                                        query = term
                                        searchFocused = false
                                        collapsedSearchChapters = []
                                        searchResultScrollOffset = nil
                                        onSearch(term)
                                    } label: {
                                        Text(term)
                                            .font(.subheadline)
                                            .foregroundStyle(.primary)
                                            .lineLimit(1)
                                            .padding(.leading, 12)
                                            .padding(.vertical, 7)
                                    }
                                    .buttonStyle(.plain)

                                    Button {
                                        withAnimation(.snappy(duration: 0.18)) {
                                            onDeleteSearchHistoryItem(term)
                                        }
                                    } label: {
                                        Image(systemName: "xmark")
                                            .font(.system(size: 10, weight: .semibold))
                                            .foregroundStyle(.tertiary)
                                            .frame(width: 24, height: 28)
                                            .contentShape(Rectangle())
                                    }
                                    .buttonStyle(.plain)
                                    .padding(.trailing, 4)
                                    .accessibilityLabel(bookDockText("删除搜索记录"))
                                }
                                .background(Color(.secondarySystemBackground), in: Capsule())
                            }
                        }
                    }
                    .padding(.horizontal, 20)
                    .padding(.vertical, 16)
                }
            } else {
                VStack(spacing: 10) {
                    Spacer(minLength: 16)
                    Image(systemName: "magnifyingglass")
                        .font(.system(size: 28, weight: .light))
                        .foregroundStyle(.tertiary)
                    Text(bookDockText("输入关键词搜索全书"))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    Spacer(minLength: 16)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .padding(.horizontal, 24)
            }
        }
    }

    // MARK: - Search Results (Grouped by Chapter)

    private var searchResultsList: some View {
        let groups = groupedMatches

        return ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0, pinnedViews: [.sectionHeaders]) {
                    if searchFailed {
                        HStack(spacing: 8) {
                            Label(
                                bookDockText(matches.isEmpty ? "搜索失败" : "仅显示部分搜索结果"),
                                systemImage: "exclamationmark.triangle"
                            )
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            Spacer()
                            Button(bookDockText("重试")) { submitSearch() }
                                .font(.caption.weight(.medium))
                        }
                        .padding(.horizontal, 20)
                        .padding(.vertical, 10)
                    }

                    if matches.isEmpty {
                        if searching {
                            VStack(spacing: 10) {
                                ProgressView()
                                Text(bookDockText("正在搜索…"))
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                            }
                            .frame(maxWidth: .infinity)
                            .padding(.top, 48)
                        } else if !searchFailed && lastSubmittedQuery == trimmedQuery {
                            VStack(spacing: 10) {
                                Image(systemName: "magnifyingglass")
                                    .font(.system(size: 28, weight: .light))
                                    .foregroundStyle(.tertiary)
                                Text(bookDockText("未找到匹配"))
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                            }
                            .frame(maxWidth: .infinity)
                            .padding(.top, 48)
                        } else if !searchFailed {
                            VStack(spacing: 10) {
                                Image(systemName: "magnifyingglass")
                                    .font(.system(size: 28, weight: .light))
                                    .foregroundStyle(.tertiary)
                                Text(bookDockText("按键盘搜索键开始搜索"))
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                            }
                            .frame(maxWidth: .infinity)
                            .padding(.top, 48)
                        }
                    } else {
                        ForEach(groups) { group in
                            let isCollapsed = collapsedSearchChapters.contains(group.id)
                            if let chapterTitle = group.chapterTitle {
                                Section {
                                    if !isCollapsed {
                                        ForEach(Array(group.items.enumerated()), id: \.element.id) { itemOffset, item in
                                            searchMatchRow(item, showDivider: itemOffset < group.items.count - 1)
                                        }
                                    }
                                } header: {
                                    searchGroupHeader(
                                        id: group.id,
                                        title: chapterTitle,
                                        count: group.items.count,
                                        collapsed: isCollapsed
                                    )
                                }
                            } else {
                                ForEach(Array(group.items.enumerated()), id: \.element.id) { itemOffset, item in
                                    searchMatchRow(item, showDivider: itemOffset < group.items.count - 1)
                                }
                            }
                        }
                        .opacity(isSearchStale ? 0.5 : 1)
                        .disabled(isSearchStale)
                        .animation(.easeOut(duration: 0.15), value: isSearchStale)
                    }
                }
                .padding(.bottom, 18)
            }
            .modifier(
                SearchScrollTrackingModifier(
                    offsetBox: searchScrollOffsetBox,
                    restoreOffset: $restoreSearchOffsetRequest
                )
            )
            .onAppear {
                if #available(iOS 18.0, *), let savedOffset = searchResultScrollOffset {
                    Task { @MainActor in
                        await Task.yield()
                        restoreSearchOffsetRequest = savedOffset
                    }
                } else if let target = searchResultScrollPosition ?? selectedMatchID {
                    Task { @MainActor in
                        await Task.yield()
                        proxy.scrollTo(target, anchor: UnitPoint(x: 0.5, y: 0.25))
                    }
                }
            }
            .onDisappear {
                if #available(iOS 18.0, *) {
                    searchResultScrollOffset = max(0, searchScrollOffsetBox.y)
                }
                if let topIndex = visibleSearchMatchIndices.min(), matches.indices.contains(topIndex) {
                    searchResultScrollPosition = matches[topIndex].id
                }
            }
        }
    }

    private func searchGroupHeader(id: String, title: String, count: Int, collapsed: Bool) -> some View {
        Button {
            withAnimation(.snappy(duration: 0.2)) {
                if collapsedSearchChapters.contains(id) {
                    collapsedSearchChapters.remove(id)
                } else {
                    collapsedSearchChapters.insert(id)
                }
            }
        } label: {
            VStack(spacing: 0) {
                HStack(spacing: 6) {
                    Image(systemName: "chevron.right")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(.secondary)
                        .rotationEffect(.degrees(collapsed ? 0 : 90))
                        .animation(.snappy(duration: 0.2), value: collapsed)
                        .frame(width: 14)

                    Text(title)
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.primary)
                        .lineLimit(1)

                    Spacer(minLength: 8)

                    Text("\(count)")
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.secondary)
                        .monospacedDigit()
                }
                .padding(.horizontal, 18)
                .padding(.vertical, 9)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(.bar)

                Divider()
                    .opacity(0.35)
            }
        }
        .buttonStyle(.plain)
    }

    @ViewBuilder
    private func searchMatchRow(_ item: SearchMatchItem, showDivider: Bool) -> some View {
        let match = item.match
        let isSelected = match.id == selectedMatchID

        Button {
            dismiss()
            onSelectMatch(match)
        } label: {
            HStack(alignment: .top, spacing: 10) {
                Text("\(item.globalIndex + 1)")
                    .font(.caption2.weight(.semibold))
                    .monospacedDigit()
                    .foregroundStyle(isSelected ? Color(.systemBackground) : .secondary)
                    .frame(minWidth: 22, minHeight: 20)
                    .padding(.horizontal, 4)
                    .background(
                        isSelected ? Color.primary : Color(.tertiarySystemFill),
                        in: RoundedRectangle(cornerRadius: 5, style: .continuous)
                    )
                    .padding(.top, 1)

                Text(highlightedExcerpt(for: match))
                    .font(.subheadline)
                    .foregroundStyle(.primary)
                    .lineLimit(3)
                    .multilineTextAlignment(.leading)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(
                isSelected ? Color.primary.opacity(0.065) : .clear,
                in: RoundedRectangle(cornerRadius: 10, style: .continuous)
            )
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .padding(.horizontal, 8)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
        .id(match.id)
        .onAppear {
            visibleSearchMatchIndices.insert(item.globalIndex)
        }
        .onDisappear {
            visibleSearchMatchIndices.remove(item.globalIndex)
        }

        if showDivider {
            Divider()
                .opacity(0.35)
                .padding(.leading, 50)
                .padding(.trailing, 20)
        }
    }

    private func highlightedExcerpt(for match: ReaderControls.SearchMatch) -> AttributedString {
        var result = AttributedString(match.pre)
        var hit = AttributedString(match.match)
        hit.inlinePresentationIntent = .stronglyEmphasized
        hit.backgroundColor = Color(red: 0.98, green: 0.80, blue: 0.08).opacity(colorScheme == .dark ? 0.28 : 0.30)
        hit.foregroundColor = .primary
        result.append(hit)
        result.append(AttributedString(match.post))
        return result
    }

    private func submitSearch() {
        let trimmed = trimmedQuery
        guard !trimmed.isEmpty else { return }
        searchFocused = false
        collapsedSearchChapters = []
        searchResultScrollOffset = nil
        onSearch(trimmed)
    }
}

private struct SearchScrollTrackingModifier: ViewModifier {
    let offsetBox: TocScrollOffsetBox
    @Binding var restoreOffset: CGFloat?

    func body(content: Content) -> some View {
        if #available(iOS 18.0, *) {
            content.modifier(
                SearchScrollTrackingIOS18Modifier(
                    offsetBox: offsetBox,
                    restoreOffset: $restoreOffset
                )
            )
        } else {
            content
        }
    }
}

@available(iOS 18.0, *)
private struct SearchScrollTrackingIOS18Modifier: ViewModifier {
    let offsetBox: TocScrollOffsetBox
    @Binding var restoreOffset: CGFloat?
    @State private var scrollPosition = ScrollPosition(edge: .top)

    func body(content: Content) -> some View {
        content
            .scrollPosition($scrollPosition)
            .onScrollGeometryChange(for: CGFloat.self) { geometry in
                geometry.contentOffset.y + geometry.contentInsets.top
            } action: { _, newOffset in
                offsetBox.y = newOffset
            }
            .onChange(of: restoreOffset) { _, target in
                guard let target else { return }
                scrollPosition.scrollTo(y: target)
                offsetBox.y = target
                restoreOffset = nil
            }
    }
}

private struct TocScrollTrackingModifier: ViewModifier {
    @Binding var isHidden: Bool
    let offsetBox: TocScrollOffsetBox
    @Binding var restoreOffset: CGFloat?

    func body(content: Content) -> some View {
        if #available(iOS 18.0, *) {
            content.modifier(
                TocScrollTrackingIOS18Modifier(
                    isHidden: $isHidden,
                    offsetBox: offsetBox,
                    restoreOffset: $restoreOffset
                )
            )
        } else {
            content
        }
    }
}

@available(iOS 18.0, *)
private struct TocScrollTrackingIOS18Modifier: ViewModifier {
    @Binding var isHidden: Bool
    let offsetBox: TocScrollOffsetBox
    @Binding var restoreOffset: CGFloat?
    @State private var scrollPosition = ScrollPosition(edge: .top)
    @State private var lastDirectionAnchorY: CGFloat = 0

    func body(content: Content) -> some View {
        content
            .scrollPosition($scrollPosition)
            .onScrollGeometryChange(for: CGFloat.self) { geometry in
                geometry.contentOffset.y + geometry.contentInsets.top
            } action: { _, newOffset in
                offsetBox.y = newOffset
                let delta = newOffset - lastDirectionAnchorY
                if newOffset <= 12 {
                    if isHidden { isHidden = false }
                    lastDirectionAnchorY = newOffset
                } else if delta > 20 && newOffset > 36 {
                    if !isHidden { isHidden = true }
                    lastDirectionAnchorY = newOffset
                } else if delta < -12 {
                    if isHidden { isHidden = false }
                    lastDirectionAnchorY = newOffset
                }
            }
            .onChange(of: restoreOffset) { _, target in
                guard let target else { return }
                scrollPosition.scrollTo(y: target)
                offsetBox.y = target
                lastDirectionAnchorY = target
                restoreOffset = nil
            }
    }
}

#if DEBUG
#Preview("目录与搜索 · 默认目录") {
    @Previewable @State var tab = ReaderContentsSheet.Tab.contents
    @Previewable @State var collapsed: Set<Int> = []
    @Previewable @State var chapterScroll: Int?
    @Previewable @State var chapterOffset: CGFloat?
    @Previewable @State var lastPositioned: Int?
    @Previewable @State var reversed = false
    @Previewable @State var searchResultScrollPosition: String?
    @Previewable @State var searchResultScrollOffset: CGFloat?
    @Previewable @State var query = ""

    Color(red: 0.96, green: 0.96, blue: 0.96)
        .ignoresSafeArea()
        .sheet(isPresented: .constant(true)) {
            ReaderContentsSheet(
                bookTitle: "我的青春恋爱物语没有问题",
                bookFormat: "epub",
                progressFraction: 0.08,
                chapters: [
                    .init(title: "第一卷 孤独者的开始", href: "#v1", depth: 0),
                    .init(title: "第1章 总而言之青春恋爱物语都是假的", href: "#ch1", depth: 1),
                    .init(title: "第2章 无论何时雪之下雪乃都是对的", href: "#ch2", depth: 1),
                    .init(title: "第3章 孤独者的战争正式开始了", href: "#ch3", depth: 1),
                    .init(title: "第4章 当约翰尼迈步回家时", href: "#ch4", depth: 1),
                    .init(title: "第5章 雪之下雪乃是个好女人", href: "#ch5", depth: 1),
                    .init(title: "第二卷 侍奉部的日常", href: "#v2", depth: 0),
                    .init(title: "第6章 侍奉部变态发现！", href: "#ch6", depth: 1),
                    .init(title: "第7章 幻想剑豪材木座参上！（上）", href: "#ch7", depth: 1),
                ],
                currentChapter: "第3章 孤独者的战争正式开始了",
                currentChapterHref: "#ch3",
                collapsedChapters: $collapsed,
                chapterScrollPosition: $chapterScroll,
                chapterScrollOffset: $chapterOffset,
                lastPositionedChapterIndex: $lastPositioned,
                reversedOrder: $reversed,
                tab: $tab,
                searchResultScrollPosition: $searchResultScrollPosition,
                searchResultScrollOffset: $searchResultScrollOffset,
                query: $query,
                lastSubmittedQuery: "",
                matches: [],
                searching: false,
                searchProgress: nil,
                searchFailed: false,
                searchTruncated: false,
                selectedMatchID: nil,
                searchHistory: ["雪之下", "侍奉部", "材木座"],
                onClearSearchHistory: {},
                onDeleteSearchHistoryItem: { _ in },
                onInvalidateSearch: {},
                onSearch: { _ in },
                onSelectChapter: { _ in },
                onSelectMatch: { _ in }
            )
        }
}

#Preview("目录与搜索 · 分组搜索结果") {
    @Previewable @State var tab = ReaderContentsSheet.Tab.search
    @Previewable @State var collapsed: Set<Int> = []
    @Previewable @State var chapterScroll: Int?
    @Previewable @State var chapterOffset: CGFloat?
    @Previewable @State var lastPositioned: Int?
    @Previewable @State var reversed = false
    @Previewable @State var searchResultScrollPosition: String?
    @Previewable @State var searchResultScrollOffset: CGFloat?
    @Previewable @State var query = "生物"

    Color(red: 0.96, green: 0.96, blue: 0.96)
        .ignoresSafeArea()
        .sheet(isPresented: .constant(true)) {
            ReaderContentsSheet(
                bookTitle: "未来简史",
                bookFormat: "epub",
                progressFraction: 0.18,
                chapters: [
                    .init(title: "第一章 人类的新议题", href: "#ch1", depth: 0),
                    .init(title: "生物贫困线", href: "#ch1-1", depth: 1),
                ],
                currentChapter: "生物贫困线",
                currentChapterHref: "#ch1-1",
                collapsedChapters: $collapsed,
                chapterScrollPosition: $chapterScroll,
                chapterScrollOffset: $chapterOffset,
                lastPositionedChapterIndex: $lastPositioned,
                reversedOrder: $reversed,
                tab: $tab,
                searchResultScrollPosition: $searchResultScrollPosition,
                searchResultScrollOffset: $searchResultScrollOffset,
                query: $query,
                lastSubmittedQuery: "生物",
                matches: [
                    .init(cfi: "preview-1", title: "第一章 人类的新议题", pre: "不同的", match: "生物", post: "会以不同的方式适应环境。"),
                    .init(cfi: "preview-2", title: "第一章 人类的新议题", pre: "现代", match: "生物", post: "技术正在重新定义生命的边界。"),
                    .init(cfi: "preview-3", title: "生物贫困线", pre: "超越", match: "生物", post: "贫困线之后，人类的下一个议题是什么？"),
                ],
                searching: true,
                searchProgress: 0.62,
                searchFailed: false,
                searchTruncated: false,
                selectedMatchID: "preview-2",
                searchHistory: ["生物", "智人"],
                onClearSearchHistory: {},
                onDeleteSearchHistoryItem: { _ in },
                onInvalidateSearch: {},
                onSearch: { _ in },
                onSelectChapter: { _ in },
                onSelectMatch: { _ in }
            )
        }
}
#endif
