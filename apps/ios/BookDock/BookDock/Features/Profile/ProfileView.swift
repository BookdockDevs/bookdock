import SwiftUI
import UIKit

struct ProfileView: View {
    let model: AppModel?
    let server: BookDockServer?
    let userID: String?
    let initialAuthor: InteractionAuthor?
    private let previewProfile: ReaderProfile?
    private let previewActivities: [ActivityItem]?

    @State private var loadedProfile: ReaderProfile?
    @State private var loadingProfile = false
    @State private var profileError: String?

    @State private var activityFilter: PersonalActivityFilter = .all
    @State private var activities: [ActivityItem] = []
    @State private var activityLoaded = false
    @State private var activityLoading = false
    @State private var activityLoadingMore = false
    @State private var activityNextCursor: String?
    @State private var activityError: String?
    @State private var activityGeneration = UUID()

    @State private var localReviews: [(book: LibraryBookItem, review: DeviceBookReview)] = []
    @State private var selectedBook: LibraryBookItem?
    @State private var createShelfForBook: LibraryBookItem?
    @State private var newShelfName = ""
    @State private var confirmingDeleteBook: LibraryBookItem?
    @Environment(\.undoManager) private var undoManager
    @Environment(\.showBookDockToast) private var showToast

    init(
        model: AppModel? = nil,
        server: BookDockServer? = nil,
        userID: String? = nil,
        initialAuthor: InteractionAuthor? = nil,
        previewProfile: ReaderProfile? = nil,
        previewActivities: [ActivityItem]? = nil
    ) {
        self.model = model
        self.server = server ?? model?.server
        self.userID = userID
        self.initialAuthor = initialAuthor
        self.previewProfile = previewProfile
        self.previewActivities = previewActivities

        let resolvedServer = server ?? model?.server
        let resolvedUserID = userID ?? resolvedServer?.account?.id
        if let previewProfile {
            _loadedProfile = State(initialValue: previewProfile)
        } else if let resolvedUserID, let cached = resolvedServer?.cachedReaderProfileValue(userID: resolvedUserID) {
            _loadedProfile = State(initialValue: cached)
        }
        if let previewActivities {
            _activities = State(initialValue: previewActivities)
            _activityLoaded = State(initialValue: true)
        } else if let resolvedUserID, let cached = resolvedServer?.cachedPersonalActivityValue(userID: resolvedUserID, type: .all) {
            _activities = State(initialValue: cached.items)
            _activityNextCursor = State(initialValue: cached.nextCursor)
            _activityLoaded = State(initialValue: true)
        }
    }

    private var activeServer: BookDockServer? {
        server ?? model?.server
    }

    private var targetUserID: String? {
        userID ?? activeServer?.account?.id
    }

    private var isOwnProfile: Bool {
        guard let userID else { return true }
        return activeServer?.account?.id == userID
    }

    private var isLocalMode: Bool {
        isOwnProfile && activeServer == nil && previewProfile == nil
    }

    private var resolvedProfile: ReaderProfile? {
        if let previewProfile { return previewProfile }
        if let loadedProfile { return loadedProfile }
        guard let targetUserID else { return nil }
        return activeServer?.cachedReaderProfileValue(userID: targetUserID)
    }

    private var resolvedActivities: [ActivityItem] {
        if let previewActivities { return previewActivities }
        if activityLoaded { return activities }
        guard let targetUserID else { return activities }
        return activeServer?.cachedPersonalActivityValue(userID: targetUserID, type: activityFilter)?.items ?? activities
    }

    private var hasResolvedActivities: Bool {
        if previewActivities != nil || activityLoaded { return true }
        guard let targetUserID else { return false }
        return activeServer?.cachedPersonalActivityValue(userID: targetUserID, type: activityFilter) != nil
    }

    private var navigationTitleText: String {
        if !isOwnProfile, let name = resolvedProfile?.author.name ?? initialAuthor?.name, !name.isEmpty {
            return name
        }
        return bookDockText("个人主页")
    }

    var body: some View {
        withBookActions(profileScrollContent)
    }

    private var profileScrollContent: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                if isLocalMode {
                    localProfileContent
                } else {
                    serverProfileContent
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.vertical, 14)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color(.systemGroupedBackground))
        .navigationTitle(navigationTitleText)
        .navigationBarTitleDisplayMode(.inline)
        .tint(.primary)
        .toolbar {
            if isOwnProfile, let model {
                ToolbarItem(placement: .topBarTrailing) {
                    NavigationLink {
                        AccountProfileView(model: model)
                    } label: {
                        Image(systemName: "gearshape")
                            .accessibilityLabel(bookDockText("资料与隐私设置"))
                    }
                }
            }
        }
        .minimalBackButton()
        .navigationDestination(item: $selectedBook) { book in
            if let model {
                AnyView(BookDetailView(model: model, initialBook: book))
            }
        }
        .task(id: targetUserID ?? "local") {
            guard previewProfile == nil else { return }
            if isLocalMode {
                loadLocalReviews()
            } else {
                await reloadAll(force: false)
            }
        }
        .refreshable {
            guard previewProfile == nil else { return }
            if isLocalMode {
                loadLocalReviews()
            } else {
                await reloadAll(force: true, userInitiated: true)
            }
        }
    }

    private func withBookActions<Content: View>(_ content: Content) -> some View {
        let deleteBook = confirmingDeleteBook
        let deletesCollectedBook = deleteBook?.serverBook?.kind == "shared"
        return content
            .alert(
                bookDockText("新建书架"),
                isPresented: Binding(get: { createShelfForBook != nil }, set: { if !$0 { createShelfForBook = nil } }),
                presenting: createShelfForBook
            ) { book in
                TextField(bookDockText("书架名称"), text: $newShelfName)
                Button(bookDockText("创建")) {
                    guard let model else { return }
                    let name = newShelfName.trimmingCharacters(in: .whitespacesAndNewlines)
                    guard !name.isEmpty else { return }
                    Task {
                        do {
                            let created = try await model.createShelf(name: name, forceDevice: !model.isConnected)
                            try await model.updateBookOrganization(for: book, shelfID: .set(created.id))
                        } catch {
                            model.showError(error)
                        }
                    }
                }
                Button(bookDockText("取消"), role: .cancel) {}
            }
            .removeBooksConfirmationDialog(
                title: deletesCollectedBook
                    ? bookDockText("彻底删除《\(deleteBook?.title ?? "")》？")
                    : bookDockText("将《\(deleteBook?.title ?? "")》移至回收站？"),
                isPresented: Binding(
                    get: { confirmingDeleteBook != nil },
                    set: { if !$0 { confirmingDeleteBook = nil } }
                ),
                includesPermanentDeletion: deletesCollectedBook
            ) { deleteReadingData in
                guard let model, let book = deleteBook else { return }
                let connection = model.server
                let account = connection?.account
                confirmingDeleteBook = nil
                Task {
                    guard model.server === connection, connection?.account == account else { return }
                    do {
                        try await model.moveToTrash(book, deleteReadingData: deleteReadingData, undoManager: undoManager)
                        await model.refreshArchive()
                        if isLocalMode {
                            loadLocalReviews()
                        } else {
                            await reloadAll(force: true)
                        }
                    } catch {
                        model.showError(error)
                    }
                }
            }
    }

    // MARK: - Local Standalone Mode

    @ViewBuilder
    private var localProfileContent: some View {
        if let model {
            heroCard(
                name: model.effectiveDisplayName,
                bio: model.effectiveBio,
                avatarKey: nil,
                avatarOverride: model.effectiveAvatarOverride,
                badgeText: nil
            )
            .padding(.horizontal, 16)

            if let summary = localReadingSummary(from: model) {
                statsGridSection(summary: summary)
                    .padding(.horizontal, 16)
            }

            let readingBooks = localCurrentlyReadingBooks(from: model)
            if !readingBooks.isEmpty {
                localShowcaseSection(books: readingBooks)
            }

            localReviewsSection
                .padding(.horizontal, 16)
        }
    }

    private func localReadingSummary(from model: AppModel) -> ProfileReadingSummary? {
        guard let summary = model.readingSummary else { return nil }
        let finishedCount = model.deviceBooks.filter { book in
            model.deviceReadStatuses[book.id] == .finished
        }.count
        return ProfileReadingSummary(
            totalSeconds: summary.totalSeconds,
            totalWordsRead: summary.totalWordsRead ?? 0,
            totalBooks: max(summary.totalBooks, model.deviceBooks.count),
            finishedBooks: max(summary.scope?.finishedBooks ?? 0, finishedCount),
            totalDays: summary.totalDays ?? 0,
            currentStreak: summary.currentStreak ?? 0,
            longestStreak: summary.longestStreak ?? 0
        )
    }

    private func localCurrentlyReadingBooks(from model: AppModel) -> [LibraryBookItem] {
        model.deviceBooks
            .filter { book in
                let status = model.deviceReadStatuses[book.id] ?? .idle
                return status == .reading || ((book.readFraction ?? 0) > 0 && status != .finished)
            }
            .sorted { ($0.lastReadAt ?? 0) > ($1.lastReadAt ?? 0) }
            .prefix(6)
            .map { .device($0, readStatus: model.deviceReadStatuses[$0.id] ?? .reading) }
    }

    @ViewBuilder
    private func localShowcaseSection(books: [LibraryBookItem]) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            sectionHeader(bookDockText("正在读"))
                .padding(.horizontal, 16)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 12) {
                    ForEach(books) { item in
                        Button {
                            selectedBook = item
                        } label: {
                            showcaseBookCard(
                                item: item,
                                title: item.title,
                                author: item.author ?? "",
                                progress: item.progress ?? 0
                            )
                        }
                        .buttonStyle(.plain)
                        .contentShape(.contextMenuPreview, RoundedRectangle(cornerRadius: 14, style: .continuous))
                        .contextMenu {
                            if let model {
                                BookContextMenuContent(
                                    book: item,
                                    model: model,
                                    inTrash: false,
                                    onShowDetail: { selectedBook = $0 },
                                    onMoveToShelf: {
                                        newShelfName = ""
                                        createShelfForBook = $0
                                    },
                                    onDelete: { confirmingDeleteBook = $0 }
                                )
                            }
                        }
                    }
                }
            }
            .contentMargins(.horizontal, 16, for: .scrollContent)
        }
    }

    @ViewBuilder
    private var localReviewsSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            sectionHeader(bookDockText("书评"))

            if localReviews.isEmpty {
                emptyCard(text: bookDockText("还没有书评"))
            } else {
                VStack(spacing: 10) {
                    ForEach(localReviews, id: \.book.id) { entry in
                        Button {
                            selectedBook = entry.book
                        } label: {
                            VStack(alignment: .leading, spacing: 6) {
                                HStack {
                                    Text(entry.book.title)
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(.primary)
                                        .lineLimit(1)
                                    Spacer()
                                    if let rating = entry.review.rating {
                                        StarRatingView(rating: rating, starSize: 12)
                                    }
                                }
                                if !entry.review.title.isEmpty {
                                    Text(entry.review.title)
                                        .font(.subheadline.weight(.medium))
                                        .foregroundStyle(.primary)
                                        .lineLimit(1)
                                }
                                let excerpt = MarkdownBlockView.plainTextExcerpt(entry.review.body, format: entry.review.bodyFormat, maxLength: 140)
                                if !excerpt.isEmpty {
                                    Text(excerpt)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(2)
                                        .multilineTextAlignment(.leading)
                                }
                                Text(RelativeTimeFormatting.relativeString(fromMs: entry.review.updatedAt))
                                    .font(.caption2)
                                    .foregroundStyle(.tertiary)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(14)
                            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }

    // MARK: - Server Mode (Own & Public)

    @ViewBuilder
    private var serverProfileContent: some View {
        if let profile = resolvedProfile {
            heroCard(
                name: profile.author.name,
                bio: profile.author.bio ?? "",
                avatarKey: profile.author.avatarKey,
                avatarOverride: nil,
                badgeText: joinedDaysText(createdAt: profile.author.createdAt)
            )
            .padding(.horizontal, 16)

            if !isOwnProfile && profile.visibility == "private" {
                emptyCard(
                    icon: "lock",
                    text: bookDockText("该用户未公开个人主页")
                )
                .padding(.horizontal, 16)
            } else {
                if (isOwnProfile || profile.showStats != false), let summary = profile.summary {
                    statsGridSection(summary: summary)
                        .padding(.horizontal, 16)
                }

                if (isOwnProfile || profile.showShowcase != false),
                   let books = profile.currentlyReading, !books.isEmpty {
                    serverShowcaseSection(books: books)
                }

                if isOwnProfile || profile.showPublicActivity == true {
                    personalActivitySection
                        .padding(.horizontal, 16)
                }
            }
        } else if loadingProfile && profileError == nil {
            DelayedLoadingView(active: true) {
                profileSkeleton
            }
            .padding(.horizontal, 16)
        } else if let profileError {
            ContentUnavailableView {
                Label(bookDockText("加载失败"), systemImage: "exclamationmark.triangle")
            } description: {
                Text(profileError)
            } actions: {
                Button(bookDockText("重试")) {
                    Task { await reloadAll(force: true) }
                }
                .buttonStyle(.bordered)
            }
            .padding(.top, 32)
            .padding(.horizontal, 16)
        } else if let initialAuthor {
            heroCard(
                name: initialAuthor.name,
                bio: "",
                avatarKey: initialAuthor.avatarKey,
                avatarOverride: nil,
                badgeText: nil
            )
            .padding(.horizontal, 16)
        }
    }

    // MARK: - Shared Sections

    private func heroCard(
        name: String,
        bio: String,
        avatarKey: String?,
        avatarOverride: UIImage?,
        badgeText: String?
    ) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .center, spacing: 14) {
                UserAvatarView(
                    avatarKey: avatarKey,
                    name: name,
                    server: activeServer,
                    size: 64,
                    overrideImage: avatarOverride
                )

                VStack(alignment: .leading, spacing: 5) {
                    Text(name)
                        .font(.title2.weight(.bold))
                        .foregroundStyle(.primary)
                        .lineLimit(1)

                    if let badgeText, !badgeText.isEmpty {
                        Text(badgeText)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                    }
                }

                Spacer(minLength: 0)
            }

            if !bio.isEmpty {
                Text(bio)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .lineSpacing(3)
            }
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private func statsGridSection(summary: ProfileReadingSummary) -> some View {
        let columns = [
            GridItem(.flexible(), spacing: 10),
            GridItem(.flexible(), spacing: 10),
        ]
        return VStack(alignment: .leading, spacing: 10) {
            sectionHeader(bookDockText("阅读概览"))

            LazyVGrid(columns: columns, spacing: 10) {
                profileStatCard(
                    title: bookDockText("总阅读时长"),
                    segments: durationSegments(summary.totalSeconds),
                    icon: "clock",
                    tint: .green
                )
                profileStatCard(
                    title: bookDockText("已读字数"),
                    segments: wordsSegments(summary.totalWordsRead),
                    icon: "character.book.closed",
                    tint: .indigo
                )
                profileStatCard(
                    title: bookDockText("读过的书"),
                    segments: [("\(summary.totalBooks)", true), (bookDockText("本"), false)],
                    icon: "books.vertical",
                    tint: .purple
                )
                profileStatCard(
                    title: bookDockText("读完的书"),
                    segments: [("\(summary.finishedBooks)", true), (bookDockText("本"), false)],
                    icon: "checkmark.circle",
                    tint: .pink
                )
                profileStatCard(
                    title: bookDockText("阅读天数"),
                    segments: [("\(summary.totalDays)", true), (bookDockText("天"), false)],
                    icon: "calendar",
                    tint: .blue
                )
                profileStatCard(
                    title: bookDockText("连续阅读"),
                    segments: [("\(summary.currentStreak)", true), (bookDockText("天"), false)],
                    subtitle: "\(bookDockText("最长")) \(summary.longestStreak) \(bookDockText("天"))",
                    icon: "flame",
                    tint: .orange
                )
            }
        }
    }

    private func profileStatCard(
        title: String,
        segments: [(text: String, isNumber: Bool)],
        subtitle: String? = nil,
        icon: String,
        tint: Color
    ) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(title)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                Spacer()
                Image(systemName: icon)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(tint)
                    .frame(width: 24, height: 24)
                    .background(tint.opacity(0.12), in: RoundedRectangle(cornerRadius: 6, style: .continuous))
            }

            formattedStatText(segments)
                .lineLimit(1)
                .minimumScaleFactor(0.8)

            Text(subtitle ?? " ")
                .font(.caption2)
                .foregroundStyle(.tertiary)
                .lineLimit(1)
                .opacity(subtitle == nil ? 0 : 1)
        }
        .padding(12)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private func formattedStatText(_ segments: [(text: String, isNumber: Bool)]) -> Text {
        segments.reduce(Text("")) { partial, seg in
            if seg.isNumber {
                return partial + Text(seg.text)
                    .font(.title3.weight(.bold).monospacedDigit())
                    .foregroundColor(.primary)
            } else {
                return partial + Text(" " + seg.text + " ")
                    .font(.caption.weight(.regular))
                    .foregroundColor(.secondary)
            }
        }
    }

    private func durationSegments(_ seconds: Int) -> [(text: String, isNumber: Bool)] {
        let totalMinutes = seconds / 60
        let hours = totalMinutes / 60
        let minutes = totalMinutes % 60
        if hours > 0 {
            if minutes > 0 {
                return [
                    ("\(hours)", true),
                    (bookDockText("小时"), false),
                    ("\(minutes)", true),
                    (bookDockText("分"), false),
                ]
            }
            return [("\(hours)", true), (bookDockText("小时"), false)]
        }
        return [("\(max(0, minutes))", true), (bookDockText("分钟"), false)]
    }

    private func wordsSegments(_ words: Int) -> [(text: String, isNumber: Bool)] {
        let metric = wordCountMetric(words)
        return [(metric.number, true), (metric.unit, false)]
    }

    private func resolvedLibraryBook(for book: ProfileReadingBook, in model: AppModel) -> LibraryBookItem {
        if let live = model.serverBooks.first(where: { $0.id == book.id })
            ?? model.serverRecentBooks.first(where: { $0.id == book.id })
            ?? model.downloadedBooks.first(where: { $0.id == book.id }) {
            let downloaded = model.downloadedBooks.contains { $0.id == live.id }
            return .server(model.applyingCatalogProgress(to: live), downloaded: downloaded)
        }
        let fallback = ServerBook(
            id: book.id,
            title: book.title,
            format: book.format,
            revisionId: nil,
            size: nil,
            author: book.author,
            coverKey: book.coverKey,
            progress: book.progress
        )
        return .server(fallback, downloaded: model.downloadedBooks.contains { $0.id == book.id })
    }

    @ViewBuilder
    private func serverShowcaseSection(books: [ProfileReadingBook]) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            sectionHeader(bookDockText("正在读"))
                .padding(.horizontal, 16)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 12) {
                    ForEach(books) { book in
                        if let model {
                            let item = resolvedLibraryBook(for: book, in: model)
                            Button {
                                selectedBook = item
                            } label: {
                                showcaseBookCard(
                                    item: item,
                                    title: book.title,
                                    author: book.author ?? "",
                                    progress: book.progress
                                )
                            }
                            .buttonStyle(.plain)
                            .contentShape(.contextMenuPreview, RoundedRectangle(cornerRadius: 14, style: .continuous))
                            .contextMenu {
                                if isOwnProfile {
                                    BookContextMenuContent(
                                        book: item,
                                        model: model,
                                        inTrash: false,
                                        onShowDetail: { selectedBook = $0 },
                                        onMoveToShelf: {
                                            newShelfName = ""
                                            createShelfForBook = $0
                                        },
                                        onDelete: { confirmingDeleteBook = $0 }
                                    )
                                }
                            }
                        } else {
                            let serverBook = ServerBook(
                                id: book.id,
                                title: book.title,
                                format: book.format,
                                revisionId: nil,
                                size: nil,
                                author: book.author,
                                coverKey: book.coverKey,
                                progress: book.progress
                            )
                            let item = LibraryBookItem.server(serverBook, downloaded: false)
                            showcaseBookCard(
                                item: item,
                                title: book.title,
                                author: book.author ?? "",
                                progress: book.progress
                            )
                        }
                    }
                }
            }
            .contentMargins(.horizontal, 16, for: .scrollContent)
        }
    }

    private func showcaseBookCard(
        item: LibraryBookItem,
        title: String,
        author: String,
        progress: Double
    ) -> some View {
        let clamped = min(100, max(0, progress))
        return HStack(spacing: 12) {
            BookCoverView(book: item, server: activeServer, compact: true)
                .frame(width: 48, height: 68)
                .shadow(color: .black.opacity(0.14), radius: 5, y: 2)

            VStack(alignment: .leading, spacing: 4) {
                Text(title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(2)
                    .multilineTextAlignment(.leading)

                if !author.isEmpty {
                    Text(author)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }

                Spacer(minLength: 2)

                HStack(spacing: 6) {
                    ProgressView(value: clamped, total: 100)
                        .tint(.primary)
                    Text("\(Int(clamped.rounded()))%")
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.secondary)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(12)
        .frame(width: 244, height: 94)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    // MARK: - Personal Activity Feed

    @ViewBuilder
    private var personalActivitySection: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                sectionHeader(bookDockText("动态"))
                Spacer()
                Menu {
                    ForEach(PersonalActivityFilter.allCases) { filter in
                        Button {
                            guard activityFilter != filter else { return }
                            activityFilter = filter
                            guard previewActivities == nil else { return }
                            Task { await loadActivities(force: false) }
                        } label: {
                            if activityFilter == filter {
                                Label(filter.label, systemImage: "checkmark")
                            } else {
                                Text(filter.label)
                            }
                        }
                    }
                } label: {
                    HStack(spacing: 4) {
                        Text(activityFilter.label)
                            .font(.caption.weight(.medium))
                        Image(systemName: "chevron.up.chevron.down")
                            .font(.caption2.weight(.semibold))
                    }
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .contentShape(Rectangle())
                }
            }

            if !hasResolvedActivities && activityError == nil {
                DelayedLoadingView(active: true) {
                    VStack(spacing: 10) {
                        ForEach(0..<3, id: \.self) { _ in
                            VStack(alignment: .leading, spacing: 8) {
                                HStack {
                                    Text("书评").font(.caption)
                                    Spacer()
                                    Text("2小时前").font(.caption2)
                                }
                                Text("动态内容占位文案，用于首次加载时的骨架占位。")
                                    .font(.subheadline)
                                    .lineLimit(2)
                            }
                            .padding(14)
                            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                        }
                    }
                    .skeletonPlaceholder()
                }
            } else if let activityError, resolvedActivities.isEmpty {
                VStack(spacing: 8) {
                    Text(activityError)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    Button(bookDockText("重试")) {
                        Task { await loadActivities(force: true) }
                    }
                    .buttonStyle(.bordered)
                    .controlSize(.small)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 20)
            } else if resolvedActivities.isEmpty {
                emptyCard(text: bookDockText("暂无动态"))
            } else {
                LazyVStack(spacing: 10) {
                    ForEach(resolvedActivities) { item in
                        ActivityCardView(
                            item: item,
                            scope: .personal,
                            model: model,
                            server: activeServer
                        )
                            .onAppear {
                                if item.id == resolvedActivities.last?.id,
                                   activityNextCursor != nil,
                                   !activityLoadingMore {
                                    Task { await loadMoreActivities() }
                                }
                            }
                    }

                    if activityLoadingMore {
                        ProgressView()
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 12)
                    }
                }
            }
        }
    }

    // MARK: - Helpers & Skeleton

    private func sectionHeader(_ title: String) -> some View {
        Text(title)
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(.secondary)
            .padding(.horizontal, 2)
    }

    private func emptyCard(icon: String? = nil, text: String) -> some View {
        VStack(spacing: 8) {
            if let icon {
                Image(systemName: icon)
                    .font(.title3)
                    .foregroundStyle(.tertiary)
            }
            Text(text)
                .font(.subheadline)
                .foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 28)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private var profileSkeleton: some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack(spacing: 14) {
                Circle()
                    .fill(Color(.tertiarySystemFill))
                    .frame(width: 64, height: 64)
                VStack(alignment: .leading, spacing: 6) {
                    Text("读者昵称占位")
                        .font(.title2.weight(.bold))
                    Text("加入 100 天")
                        .font(.caption)
                }
                Spacer()
            }
            .padding(16)
            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))

            LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 10) {
                ForEach(0..<4, id: \.self) { _ in
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .fill(Color(.secondarySystemGroupedBackground))
                        .frame(height: 86)
                }
            }
        }
        .skeletonPlaceholder()
    }

    private func joinedDaysText(createdAt: Int?) -> String? {
        guard let createdAt, createdAt > 0 else { return nil }
        let days = max(1, Int((Date().timeIntervalSince1970 - TimeInterval(createdAt) / 1000) / 86_400))
        return "\(bookDockText("加入")) \(days) \(bookDockText("天"))"
    }

    // MARK: - Data Loading

    private func loadLocalReviews() {
        guard let model else { return }
        var collected: [(book: LibraryBookItem, review: DeviceBookReview)] = []
        for book in model.deviceBooks {
            if let review = try? DeviceReadingRecords(content: book.content).review() {
                let status = model.deviceReadStatuses[book.id] ?? .idle
                collected.append((.device(book, readStatus: status), review))
            }
        }
        localReviews = collected.sorted { $0.review.updatedAt > $1.review.updatedAt }
    }

    private func reloadAll(force: Bool, userInitiated: Bool = false) async {
        if isOwnProfile && !userInitiated {
            async let profileTask: Bool = loadProfile(force: force, userInitiated: false)
            async let activityTask: Void = loadActivities(force: force, userInitiated: false)
            _ = await (profileTask, activityTask)
            return
        }
        let profileFailed = await loadProfile(force: force, userInitiated: userInitiated)
        if let profile = resolvedProfile,
           isOwnProfile || (profile.visibility != "private" && profile.showPublicActivity == true) {
            await loadActivities(force: force, userInitiated: userInitiated && !profileFailed)
        }
    }

    @discardableResult
    private func loadProfile(force: Bool, userInitiated: Bool = false) async -> Bool {
        guard let activeServer, let targetUserID else { return false }
        loadingProfile = resolvedProfile == nil
        defer { loadingProfile = false }
        do {
            let result = try await activeServer.cachedReaderProfile(userID: targetUserID, force: force)
            guard !Task.isCancelled else { return false }
            loadedProfile = result
            profileError = nil
            return false
        } catch {
            guard !Task.isCancelled, !BookDockServer.isCancellation(error) else { return false }
            if (error as? ServerError)?.deniesAccess == true {
                loadedProfile = nil
            }
            profileError = BookDockServer.userFacingMessage(for: error)
            if userInitiated, resolvedProfile != nil {
                showToast.error(error)
            }
            return true
        }
    }

    private func loadActivities(force: Bool, userInitiated: Bool = false) async {
        guard let activeServer, let targetUserID else { return }
        let generation = UUID()
        activityGeneration = generation
        let filter = activityFilter
        if let cached = activeServer.cachedPersonalActivityValue(userID: targetUserID, type: filter), !force {
            activities = cached.items
            activityNextCursor = cached.nextCursor
            activityLoaded = true
        }
        activityLoading = !hasResolvedActivities
        activityError = nil
        defer { if activityGeneration == generation { activityLoading = false } }
        do {
            let page = try await activeServer.cachedPersonalActivity(userID: targetUserID, type: filter, force: force)
            guard activityGeneration == generation, !Task.isCancelled else { return }
            activities = page.items
            activityNextCursor = page.nextCursor
            activityLoaded = true
            activityError = nil
        } catch {
            guard activityGeneration == generation, !Task.isCancelled, !BookDockServer.isCancellation(error) else { return }
            activityError = BookDockServer.userFacingMessage(for: error)
            if userInitiated, !resolvedActivities.isEmpty {
                showToast.error(error)
            }
        }
    }

    private func loadMoreActivities() async {
        guard let activeServer, let targetUserID, let cursor = activityNextCursor,
              !activityLoading, !activityLoadingMore else { return }
        let generation = activityGeneration
        let filter = activityFilter
        activityLoadingMore = true
        defer { activityLoadingMore = false }
        do {
            let page = try await activeServer.personalActivity(userID: targetUserID, type: filter, cursor: cursor)
            guard activityGeneration == generation, !Task.isCancelled else { return }
            let existingIDs = Set(activities.map(\.id))
            let fresh = page.items.filter { !existingIDs.contains($0.id) }
            activities.append(contentsOf: fresh)
            activityNextCursor = page.nextCursor
        } catch {
            guard activityGeneration == generation, !Task.isCancelled, !BookDockServer.isCancellation(error) else { return }
            activityError = BookDockServer.userFacingMessage(for: error)
        }
    }
}

#if DEBUG
#Preview("个人主页（已登录）") {
    let profile = ReaderProfile(
        author: .init(id: "u1", name: "林语堂", avatarKey: nil, bio: "夜读三体，昼写代码。", createdAt: 1_700_000_000_000),
        isOwner: true,
        visibility: "public",
        showStats: true,
        showShowcase: true,
        showPublicActivity: true,
        summary: .init(totalSeconds: 45_600, totalWordsRead: 328_000, totalBooks: 18, finishedBooks: 11, totalDays: 42, currentStreak: 5, longestStreak: 14),
        currentlyReading: [
            .init(id: "b1", title: "三体Ⅱ·黑暗森林", author: "刘慈欣", format: "epub", coverKey: nil, progress: 64),
            .init(id: "b2", title: "人类简史", author: "尤瓦尔·赫拉利", format: "epub", coverKey: nil, progress: 28),
        ],
        reviews: nil
    )
    let items: [ActivityItem] = [
        ActivityItem(
            eventId: "e1",
            kind: "review",
            eventType: "review.published",
            occurredAt: Int(Date().timeIntervalSince1970 * 1000) - 3600 * 1000,
            actor: .init(id: "u1", name: "林语堂", avatarKey: nil),
            visibility: "shared",
            libraryId: nil,
            payload: .review(
                target: .init(reviewId: "r1", libraryBookId: nil, bookVersionId: "b1"),
                content: .init(workTitle: "三体Ⅱ·黑暗森林", libraryName: "科幻书房", title: "冷峻而宏大的宇宙史诗", excerpt: "黑暗森林法则的推演极具说服力。", ratingHalves: 9)
            )
        ),
    ]
    return NavigationStack {
        ProfileView(model: .preview(), previewProfile: profile, previewActivities: items)
    }
}

#Preview("个人主页（本机模式）") {
    NavigationStack {
        ProfileView(model: .preview())
    }
}

#Preview("他人主页（私密）") {
    let profile = ReaderProfile(
        author: .init(id: "u2", name: "周作人", avatarKey: nil, bio: nil, createdAt: 1_700_000_000_000),
        isOwner: false,
        visibility: "private",
        showStats: false,
        showShowcase: false,
        showPublicActivity: false,
        summary: nil,
        currentlyReading: nil,
        reviews: nil
    )
    return NavigationStack {
        ProfileView(userID: "u2", previewProfile: profile)
    }
}
#endif
