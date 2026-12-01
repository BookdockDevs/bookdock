import SwiftUI

struct ReaderContentsSheet: View {
    let bookTitle: String
    let bookFormat: String
    var coverBook: LibraryBookItem? = nil
    var server: BookDockServer? = nil
    let progressFraction: Double?
    let chapters: [ReaderControls.Chapter]
    let currentChapter: String?
    @Binding var query: String
    let matches: [ReaderControls.SearchMatch]
    let searching: Bool
    let searchFailed: Bool
    let searchGeneration: Int
    let onSearch: (String) -> Void
    let onSelectChapter: (ReaderControls.Chapter) -> Void
    let onSelectMatch: (ReaderControls.SearchMatch) -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme
    @FocusState private var searchFocused: Bool
    @State private var lastSubmittedQuery = ""

    private var trimmedQuery: String {
        query.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var hasNestedChapters: Bool {
        chapters.contains { $0.depth > 0 }
    }

    private var currentChapterIndex: Int? {
        guard let target = currentChapter?.trimmingCharacters(in: .whitespacesAndNewlines),
              !target.isEmpty else { return nil }
        return chapters.firstIndex {
            $0.title.trimmingCharacters(in: .whitespacesAndNewlines) == target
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
            Divider()
                .opacity(0.6)

            Group {
                if trimmedQuery.isEmpty {
                    chaptersList
                } else {
                    searchResultsList
                }
            }
            .listStyle(.plain)
            .scrollDismissesKeyboard(.interactively)
        }
        .background(Color(.systemBackground))
        .safeAreaInset(edge: .bottom, spacing: 0) {
            searchBar
        }
        .onChange(of: query) { _, newValue in
            if newValue.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                lastSubmittedQuery = ""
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
        .padding(.top, 20)
        .padding(.bottom, 14)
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
                    lastSubmittedQuery = ""
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.subheadline)
                        .foregroundStyle(.tertiary)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(bookDockText("清除"))
            }
        }
        .padding(.horizontal, 14)
        .frame(height: 44)
        .background(.regularMaterial, in: Capsule())
        .overlay(
            Capsule()
                .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
        )
        .shadow(color: .black.opacity(0.06), radius: 10, y: 3)
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .padding(.bottom, 10)
    }

    private var chaptersList: some View {
        ScrollViewReader { proxy in
            List {
                if chapters.isEmpty {
                    ContentUnavailableView(
                        bookDockText("暂无目录"),
                        systemImage: "list.bullet"
                    )
                    .listRowSeparator(.hidden)
                } else {
                    ForEach(chapters.indices, id: \.self) { index in
                        let chapter = chapters[index]
                        let isCurrent = index == currentChapterIndex
                        let indent = CGFloat(min(chapter.depth, 4)) * 18
                        let isTopSection = hasNestedChapters && chapter.depth == 0

                        Button {
                            dismiss()
                            onSelectChapter(chapter)
                        } label: {
                            HStack(spacing: 8) {
                                Text(chapter.title)
                                    .font(isTopSection ? .body.weight(.semibold) : .subheadline.weight(isCurrent ? .semibold : .regular))
                                    .foregroundStyle(.primary)
                                    .lineLimit(2)
                                    .multilineTextAlignment(.leading)
                                Spacer(minLength: 0)
                            }
                            .padding(.leading, indent)
                            .padding(.vertical, 10)
                            .padding(.horizontal, 12)
                            .background(
                                isCurrent
                                    ? Color(.secondarySystemFill)
                                    : Color.clear,
                                in: RoundedRectangle(cornerRadius: 10, style: .continuous)
                            )
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .id(index)
                        .listRowInsets(EdgeInsets(top: 1, leading: 8, bottom: 1, trailing: 8))
                        .listRowSeparator(isCurrent ? .hidden : .visible)
                        .alignmentGuide(.listRowSeparatorLeading) { dimensions in
                            dimensions[.leading] + 12 + indent
                        }
                    }
                }
            }
            .onAppear {
                if let currentChapterIndex {
                    DispatchQueue.main.async {
                        proxy.scrollTo(currentChapterIndex, anchor: .center)
                    }
                }
            }
        }
    }

    @ViewBuilder
    private var searchResultsList: some View {
        if searching {
            VStack(spacing: 12) {
                ProgressView()
                Text(bookDockText("正在搜索…"))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if searchFailed {
            ContentUnavailableView(
                bookDockText("搜索失败"),
                systemImage: "exclamationmark.triangle"
            )
        } else if matches.isEmpty && lastSubmittedQuery == trimmedQuery {
            ContentUnavailableView(
                bookDockText("未找到匹配"),
                systemImage: "magnifyingglass"
            )
        } else {
            List {
                if lastSubmittedQuery != trimmedQuery {
                    Button {
                        submitSearch()
                    } label: {
                        Label(String(format: bookDockText("搜索「%@」"), trimmedQuery), systemImage: "magnifyingglass")
                    }
                }

                ForEach(Array(matches.enumerated()), id: \.offset) { _, match in
                    Button {
                        dismiss()
                        onSelectMatch(match)
                    } label: {
                        VStack(alignment: .leading, spacing: 4) {
                            if let title = match.title, !title.isEmpty {
                                Text(title)
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }
                            Text(highlightedExcerpt(match.text, query: lastSubmittedQuery.isEmpty ? trimmedQuery : lastSubmittedQuery))
                                .font(.subheadline)
                                .foregroundStyle(.primary)
                                .lineLimit(3)
                        }
                        .padding(.vertical, 4)
                    }
                }
            }
        }
    }

    private func highlightedExcerpt(_ text: String, query: String) -> AttributedString {
        var attributed = AttributedString(text)
        guard !query.isEmpty else { return attributed }
        var searchStart = attributed.startIndex
        while searchStart < attributed.endIndex,
              let range = attributed[searchStart..<attributed.endIndex].range(of: query, options: .caseInsensitive) {
            attributed[range].foregroundColor = .accentColor
            attributed[range].font = .subheadline.weight(.semibold)
            searchStart = range.upperBound
        }
        return attributed
    }

    private func submitSearch() {
        let trimmed = trimmedQuery
        guard !trimmed.isEmpty else { return }
        searchFocused = false
        lastSubmittedQuery = trimmed
        onSearch(trimmed)
    }
}

#if DEBUG
#Preview("目录") {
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
                query: .constant(""),
                matches: [],
                searching: false,
                searchFailed: false,
                searchGeneration: 0,
                onSearch: { _ in },
                onSelectChapter: { _ in },
                onSelectMatch: { _ in }
            )
        }
}
#endif
