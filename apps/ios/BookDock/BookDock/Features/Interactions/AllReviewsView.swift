import SwiftUI

struct AllReviewsView: View {
    enum FilterTab: String, CaseIterable, Identifiable {
        case all, mine
        var id: String { rawValue }
    }

    enum SortOption: String, CaseIterable, Identifiable {
        case newest, oldest, highest, lowest
        var id: String { rawValue }

        var label: String {
            switch self {
            case .newest: return bookDockText("最新")
            case .oldest: return bookDockText("最早")
            case .highest: return bookDockText("最高评分")
            case .lowest: return bookDockText("最低评分")
            }
        }
    }

    let book: LibraryBookItem
    let server: BookDockServer?
    let initialContext: InstanceReviewContext?
    var onChanged: (() async -> Void)? = nil

    @State private var context: InstanceReviewContext?
    @State private var filterTab: FilterTab = .all
    @State private var sortOption: SortOption = .newest
    @State private var loading = false
    @State private var editorTarget: EditorTarget?
    @State private var deletingReview: InstanceReview?
    @State private var errorMessage: String?

    private enum EditorTarget: Identifiable {
        case server(String, InstanceReviewContext.Composer, InstanceReview?, BookDockServer)

        var id: String {
            switch self {
            case let .server(versionID, _, existing, _):
                return "\(versionID):\(existing?.id ?? "new")"
            }
        }
    }

    init(
        book: LibraryBookItem,
        server: BookDockServer?,
        initialContext: InstanceReviewContext? = nil,
        onChanged: (() async -> Void)? = nil
    ) {
        self.book = book
        self.server = server
        self.initialContext = initialContext
        self.onChanged = onChanged
        if let initialContext {
            _context = State(initialValue: initialContext)
        } else if let serverBook = book.serverBook, let server {
            _context = State(initialValue: server.cachedReviewContext(bookVersionID: serverBook.id))
        }
    }

    private var resolvedContext: InstanceReviewContext? {
        context ?? initialContext ?? book.serverBook.flatMap { server?.cachedReviewContext(bookVersionID: $0.id) }
    }

    private var combinedReviews: [InstanceReview] {
        guard let ctx = resolvedContext else { return [] }
        var list = ctx.reviews
        if let own = ctx.own, !list.contains(where: { $0.id == own.id }) {
            list.insert(own, at: 0)
        }
        return list
    }

    private var filteredReviews: [InstanceReview] {
        let base: [InstanceReview]
        if filterTab == .mine, let own = resolvedContext?.own {
            base = [own]
        } else {
            base = combinedReviews
        }
        return base.sorted { compareReviews($0, $1) }
    }

    private func compareReviews(_ a: InstanceReview, _ b: InstanceReview) -> Bool {
        switch sortOption {
        case .newest:
            if a.createdAt != b.createdAt { return a.createdAt > b.createdAt }
            return a.id < b.id
        case .oldest:
            if a.createdAt != b.createdAt { return a.createdAt < b.createdAt }
            return a.id < b.id
        case .highest:
            let ra = a.rating ?? 0
            let rb = b.rating ?? 0
            if ra != rb { return ra > rb }
            if a.createdAt != b.createdAt { return a.createdAt > b.createdAt }
            return a.id < b.id
        case .lowest:
            let ra = a.rating ?? 0
            let rb = b.rating ?? 0
            if ra != rb { return ra < rb }
            if a.createdAt != b.createdAt { return a.createdAt > b.createdAt }
            return a.id < b.id
        }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                if let summary = resolvedContext?.summary, summary.count > 0 {
                    RatingDistributionView(summary: summary)
                }

                filterAndSortBar

                if let errorMessage, resolvedContext != nil {
                    HStack(spacing: 8) {
                        Text(errorMessage)
                            .font(.footnote)
                            .foregroundStyle(.red)
                        Spacer(minLength: 8)
                        Button(bookDockText("重试")) {
                            Task { await reload(force: true) }
                        }
                        .font(.footnote.weight(.medium))
                    }
                }

                if resolvedContext == nil && loading {
                    DelayedLoadingView(active: true) {
                        ProgressView()
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 32)
                    }
                } else if resolvedContext == nil, let errorMessage {
                    ContentUnavailableView {
                        Label(bookDockText("加载失败"), systemImage: "exclamationmark.triangle")
                    } description: {
                        Text(errorMessage)
                    } actions: {
                        Button(bookDockText("重试")) {
                            Task { await reload(force: true) }
                        }
                    }
                    .padding(.top, 24)
                } else if filteredReviews.isEmpty {
                    ContentUnavailableView(
                        bookDockText("暂无书评"),
                        systemImage: "text.quote"
                    )
                    .padding(.top, 24)
                } else {
                    LazyVStack(spacing: 12) {
                        ForEach(filteredReviews) { review in
                            reviewCard(review)
                        }
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 14)
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle(bookDockText("全部书评"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if let ctx = resolvedContext,
               let server,
               server.account != nil,
               ctx.composer.eligible,
               let versionID = ctx.composer.bookVersionId {
                ToolbarItem(placement: .topBarTrailing) {
                    Button(ctx.own != nil ? bookDockText("编辑书评") : bookDockText("写书评")) {
                        editorTarget = .server(versionID, ctx.composer, ctx.own, server)
                    }
                }
            }
        }
        .task {
            await reload(force: false)
        }
        .refreshable {
            await reload(force: true)
        }
        .sheet(item: $editorTarget) { target in
            switch target {
            case let .server(versionID, composer, existing, activeServer):
                BookReviewEditorSheet(mode: .server(
                    bookVersionID: versionID,
                    composer: composer,
                    existing: existing,
                    server: activeServer
                )) {
                    activeServer.invalidateReviewContextCache()
                    activeServer.invalidateProfileCaches()
                    await reload(force: true)
                    await onChanged?()
                }
            }
        }
        .alert(
            bookDockText("删除书评？"),
            isPresented: Binding(
                get: { deletingReview != nil },
                set: { if !$0 { deletingReview = nil } }
            )
        ) {
            Button(bookDockText("删除"), role: .destructive) {
                if let review = deletingReview {
                    deletingReview = nil
                    deleteReview(review)
                }
            }
            Button(bookDockText("取消"), role: .cancel) {
                deletingReview = nil
            }
        }
    }

    @ViewBuilder
    private var filterAndSortBar: some View {
        HStack(spacing: 12) {
            if resolvedContext?.own != nil {
                Picker(bookDockText("筛选"), selection: $filterTab) {
                    Text(bookDockText("全部")).tag(FilterTab.all)
                    Text(bookDockText("我的")).tag(FilterTab.mine)
                }
                .pickerStyle(.segmented)
                .frame(maxWidth: 160)
            } else {
                Text("\(combinedReviews.count) \(bookDockText("条书评"))")
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.secondary)
            }

            Spacer()

            Menu {
                ForEach(SortOption.allCases) { option in
                    Button {
                        sortOption = option
                    } label: {
                        if sortOption == option {
                            Label(option.label, systemImage: "checkmark")
                        } else {
                            Text(option.label)
                        }
                    }
                }
            } label: {
                HStack(spacing: 4) {
                    Image(systemName: "arrow.up.arrow.down")
                        .font(.caption)
                    Text(sortOption.label)
                        .font(.caption.weight(.medium))
                }
                .foregroundStyle(.secondary)
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(Color(.secondarySystemGroupedBackground), in: Capsule())
            }
        }
    }

    private func reviewCard(_ review: InstanceReview) -> some View {
        let excerpt = review.body.map { MarkdownBlockView.plainTextExcerpt($0, format: review.bodyFormat, maxLength: 220) } ?? ""
        return VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .center, spacing: 8) {
                NavigationLink {
                    AnyView(ProfileView(server: server, userID: review.author.id, initialAuthor: review.author))
                } label: {
                    HStack(spacing: 8) {
                        UserAvatarView(
                            avatarKey: review.author.avatarKey,
                            name: review.author.name,
                            server: server,
                            size: 32
                        )
                        VStack(alignment: .leading, spacing: 2) {
                            HStack(spacing: 5) {
                                Text(review.author.name)
                                    .font(.subheadline.weight(.medium))
                                    .foregroundStyle(.primary)
                                    .lineLimit(1)

                                if review.own {
                                    Text(bookDockText("我"))
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                        .padding(.horizontal, 5)
                                        .padding(.vertical, 1)
                                        .background(Color(.tertiarySystemFill), in: Capsule())
                                }

                                if review.visibility == .private {
                                    Image(systemName: "lock.fill")
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                }
                            }
                            Text(RelativeTimeFormatting.relativeString(fromMs: review.createdAt))
                                .font(.caption2)
                                .foregroundStyle(.tertiary)
                        }
                    }
                }
                .buttonStyle(.plain)

                Spacer()

                if let rating = review.rating {
                    StarRatingView(rating: rating, starSize: 12)
                }

                if review.own || review.canDelete {
                    Menu {
                        if review.own, let ctx = resolvedContext, let versionID = ctx.composer.bookVersionId, let server {
                            Button(bookDockText("编辑")) {
                                editorTarget = .server(versionID, ctx.composer, review, server)
                            }
                        }
                        if review.canDelete {
                            Button(bookDockText("删除"), role: .destructive) {
                                deletingReview = review
                            }
                        }
                    } label: {
                        Image(systemName: "ellipsis")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .frame(width: 24, height: 24)
                    }
                }
            }

            NavigationLink {
                DiscussionDetailView(target: .review(id: review.id), server: server)
            } label: {
                VStack(alignment: .leading, spacing: 6) {
                    if let title = review.title, !title.isEmpty {
                        Text(title)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.primary)
                            .multilineTextAlignment(.leading)
                    }
                    if !excerpt.isEmpty {
                        Text(excerpt)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .lineSpacing(3)
                            .lineLimit(4)
                            .multilineTextAlignment(.leading)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if review.visibility == .shared {
                HStack(spacing: 16) {
                    Button {
                        toggleLike(review)
                    } label: {
                        HStack(spacing: 4) {
                            Image(systemName: review.liked ? "heart.fill" : "heart")
                                .font(.caption)
                                .foregroundStyle(review.liked ? .red : .secondary)
                            Text("\(review.likeCount)")
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                    }
                    .buttonStyle(.plain)
                    .disabled(server == nil)

                    NavigationLink {
                        DiscussionDetailView(target: .review(id: review.id), server: server)
                    } label: {
                        HStack(spacing: 4) {
                            Image(systemName: "bubble.right")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            Text("\(review.commentCount)")
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                    }
                    .buttonStyle(.plain)

                    Spacer()
                }
            }
        }
        .padding(14)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private func reload(force: Bool) async {
        guard let serverBook = book.serverBook, let server, server.account != nil else { return }
        loading = resolvedContext == nil
        defer { loading = false }
        do {
            let loaded = try await server.cachedReviewContext(bookVersionID: serverBook.id, force: force)
            guard !Task.isCancelled else { return }
            context = loaded
            if loaded.own == nil && filterTab == .mine {
                filterTab = .all
            }
            errorMessage = nil
        } catch {
            guard !Task.isCancelled, !BookDockServer.isCancellation(error) else { return }
            if let error = error as? ServerError, error.deniesAccess || error.httpStatus == 404 {
                context = nil
            }
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func toggleLike(_ review: InstanceReview) {
        guard let server else { return }
        Task { @MainActor in
            do {
                try await server.setLiked(!review.liked, in: .review(review.id))
                server.invalidateReviewContextCache()
                await reload(force: true)
                await onChanged?()
            } catch {
                if !BookDockServer.isCancellation(error) {
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
            }
        }
    }

    private func deleteReview(_ review: InstanceReview) {
        guard let server else { return }
        Task { @MainActor in
            do {
                try await server.deleteReview(review.id)
                server.invalidateReviewContextCache()
                server.invalidateProfileCaches()
                await reload(force: true)
                await onChanged?()
            } catch {
                if !BookDockServer.isCancellation(error) {
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
            }
        }
    }
}

#if DEBUG
#Preview("全部书评") {
    let now = Int(Date().timeIntervalSince1970 * 1000)
    let r1 = InstanceReview(
        id: "r1", rating: 4.5, title: "宏大而克制",
        body: "黑暗森林法则的推演极具说服力。",
        bodyFormat: .markdown, visibility: .shared,
        source: nil, privateLibraryBookId: nil, provenance: nil,
        author: .init(id: "u1", name: "林语堂", avatarKey: nil),
        own: true, canDelete: true, likeCount: 12, liked: true, commentCount: 4,
        createdAt: now - 3600 * 1000, updatedAt: now - 3600 * 1000, editedAt: nil, files: nil
    )
    let r2 = InstanceReview(
        id: "r2", rating: 5.0, title: nil,
        body: "给岁月以文明，而不是给文明以岁月。",
        bodyFormat: .markdown, visibility: .shared,
        source: nil, privateLibraryBookId: nil, provenance: nil,
        author: .init(id: "u2", name: "周作人", avatarKey: nil),
        own: false, canDelete: false, likeCount: 5, liked: false, commentCount: 1,
        createdAt: now - 86_400 * 1000, updatedAt: now - 86_400 * 1000, editedAt: nil, files: nil
    )
    let ctx = InstanceReviewContext(
        composer: .init(anchor: "source", eligible: true, sourceReadable: true, canPublishShared: true, defaultVisibility: .shared, existing: r1, bookVersionId: "bv1"),
        own: r1,
        summary: .init(average: 4.8, count: 2, distribution: [.init(rating: 5.0, count: 1), .init(rating: 4.5, count: 1)]),
        reviews: [r1, r2]
    )
    let serverBook = ServerBook(id: "bv1", title: "三体Ⅱ·黑暗森林", format: "epub", revisionId: "rev1", size: 1024)
    return NavigationStack {
        AllReviewsView(book: .server(serverBook, downloaded: false), server: nil, initialContext: ctx)
    }
}
#endif
