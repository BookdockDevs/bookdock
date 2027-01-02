import SwiftUI

struct BookReviewMenuState: Equatable {
    var canCompose = false
    var hasOwnReview = false
}

struct BookReviewSectionView: View {
    let book: LibraryBookItem
    var model: AppModel? = nil
    let server: BookDockServer?
    private let previewContext: InstanceReviewContext?
    private let hideWhenEmpty: Bool
    private let composeRequestID: Int
    private let onMenuStateChange: ((BookReviewMenuState) -> Void)?

    @State private var deviceReview: DeviceBookReview?
    @State private var serverContext: InstanceReviewContext?
    @State private var accessDenied = false
    @State private var loading = false
    @State private var editorMode: EditorTarget?
    @State private var deletingDeviceReview = false
    @State private var deletingServerReview: InstanceReview?
    @State private var errorMessage: String?

    init(
        book: LibraryBookItem,
        model: AppModel? = nil,
        server: BookDockServer? = nil,
        previewContext: InstanceReviewContext? = nil,
        hideWhenEmpty: Bool = false,
        composeRequestID: Int = 0,
        onMenuStateChange: ((BookReviewMenuState) -> Void)? = nil
    ) {
        self.book = book
        self.model = model
        self.server = server ?? model?.server
        self.previewContext = previewContext
        self.hideWhenEmpty = hideWhenEmpty
        self.composeRequestID = composeRequestID
        self.onMenuStateChange = onMenuStateChange
    }

    private var resolvedServerContext: InstanceReviewContext? {
        if let previewContext { return previewContext }
        guard !accessDenied, let server, server.account != nil, let serverBook = book.serverBook else { return nil }
        return serverContext ?? server.cachedReviewContext(bookVersionID: serverBook.id)
    }

    private var menuState: BookReviewMenuState {
        if book.deviceBook != nil {
            return BookReviewMenuState(canCompose: true, hasOwnReview: deviceReview != nil)
        }
        let context = resolvedServerContext
        let canCompose = server?.account != nil
            && context?.composer.eligible == true
            && context?.composer.bookVersionId != nil
        return BookReviewMenuState(canCompose: canCompose, hasOwnReview: context?.own != nil)
    }

    private enum EditorTarget: Identifiable {
        case device(ReadingContent, DeviceBookReview?)
        case server(String, InstanceReviewContext.Composer, InstanceReview?, BookDockServer)

        var id: String {
            switch self {
            case .device: return "device"
            case let .server(versionID, _, existing, _): return "server:\(versionID):\(existing?.id ?? "new")"
            }
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            if let deviceBook = book.deviceBook {
                deviceSectionContent(deviceBook)
            } else if book.serverBook != nil {
                serverSectionContent
            }

            if let errorMessage {
                HStack(spacing: 8) {
                    Text(errorMessage)
                        .font(.caption)
                        .foregroundStyle(.red)
                    Spacer(minLength: 8)
                    Button(bookDockText("重试")) {
                        Task { await reload(force: true) }
                    }
                    .font(.caption.weight(.medium))
                }
            }
        }
        .task(id: book.id) {
            guard previewContext == nil else { return }
            await reload()
        }
        .onChange(of: menuState, initial: true) { _, state in
            onMenuStateChange?(state)
        }
        .onChange(of: composeRequestID) { _, newValue in
            guard newValue > 0 else { return }
            openComposeEditor()
        }
        .sheet(item: $editorMode) { target in
            switch target {
            case let .device(content, existing):
                BookReviewEditorSheet(mode: .device(content: content, existing: existing)) {
                    await reload()
                }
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
                }
            }
        }
        .alert(bookDockText("删除书评？"), isPresented: $deletingDeviceReview) {
            Button(bookDockText("删除"), role: .destructive) {
                deleteDeviceReview()
            }
            Button(bookDockText("取消"), role: .cancel) {}
        }
        .alert(
            bookDockText("删除书评？"),
            isPresented: Binding(
                get: { deletingServerReview != nil },
                set: { if !$0 { deletingServerReview = nil } }
            )
        ) {
            Button(bookDockText("删除"), role: .destructive) {
                if let review = deletingServerReview {
                    deletingServerReview = nil
                    deleteServerReview(review)
                }
            }
            Button(bookDockText("取消"), role: .cancel) {
                deletingServerReview = nil
            }
        }
    }

    @ViewBuilder
    private func deviceSectionContent(_ deviceBook: DeviceBook) -> some View {
        if let review = deviceReview {
            HStack {
                Text(bookDockText("书评"))
                    .font(.title3.weight(.bold))
                    .foregroundStyle(.primary)
                Spacer()
            }

            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    if let rating = review.rating {
                        StarRatingView(rating: rating, starSize: 14)
                        Text(String(format: "%.1f", rating))
                            .font(.caption.weight(.semibold).monospacedDigit())
                            .foregroundStyle(.secondary)
                    } else {
                        Text(bookDockText("私密书评"))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }

                    Spacer()

                    Button(bookDockText("编辑")) {
                        editorMode = .device(deviceBook.content, review)
                    }
                    .font(.caption)
                    .foregroundStyle(.secondary)

                    Button(bookDockText("删除"), role: .destructive) {
                        deletingDeviceReview = true
                    }
                    .font(.caption)
                }

                if !review.title.isEmpty {
                    Text(review.title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                }

                let trimmedBody = review.body.trimmingCharacters(in: .whitespacesAndNewlines)
                if !trimmedBody.isEmpty {
                    if review.bodyFormat == .markdown {
                        MarkdownBlockView(content: review.body, bodyFont: .subheadline, server: nil)
                    } else {
                        Text(trimmedBody)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .lineSpacing(4)
                    }
                }
            }
            .padding(16)
            .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        } else if !hideWhenEmpty {
            HStack {
                Text(bookDockText("书评"))
                    .font(.title3.weight(.bold))
                    .foregroundStyle(.primary)
                Spacer()
            }
            emptyReviewCard(
                actionTitle: bookDockText("写书评"),
                action: { editorMode = .device(deviceBook.content, nil) }
            )
        }
    }

    @ViewBuilder
    private var serverSectionContent: some View {
        let context = resolvedServerContext
        let summary = context?.summary
        let own = context?.own
        let allVisible: [InstanceReview] = {
            guard let context else { return [] }
            var list = context.reviews
            if let own, !list.contains(where: { $0.id == own.id }) {
                list.insert(own, at: 0)
            }
            return list
        }()
        let featured = pickFeaturedReview(from: allVisible, own: own)

        let canWriteOwn = context != nil
            && server != nil
            && server?.account != nil
            && (context?.composer.eligible ?? false)
            && context?.composer.bookVersionId != nil
            && own == nil

        let hasReviews = featured != nil || (summary?.count ?? 0) > 0
        if hasReviews || (!hideWhenEmpty && !(context == nil && loading)) || (!hideWhenEmpty && context == nil && loading) {
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 8) {
                    if allVisible.count > 1, let context {
                        NavigationLink {
                            AllReviewsView(book: book, model: model, server: server, initialContext: context) {
                                await reload(force: true)
                            }
                        } label: {
                            HStack(spacing: 5) {
                                Text(bookDockText("书评"))
                                    .font(.title3.weight(.bold))
                                    .foregroundStyle(.primary)
                                Text("\(allVisible.count)")
                                    .font(.caption.weight(.medium).monospacedDigit())
                                    .foregroundStyle(.secondary)
                                Image(systemName: "chevron.right")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.tertiary)
                            }
                        }
                        .buttonStyle(.plain)
                    } else {
                        Text(bookDockText("书评"))
                            .font(.title3.weight(.bold))
                            .foregroundStyle(.primary)
                    }

                    Spacer()

                    if featured != nil && canWriteOwn,
                       let context, let server, let versionID = context.composer.bookVersionId {
                        Button(bookDockText("写书评")) {
                            editorMode = .server(versionID, context.composer, nil, server)
                        }
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.primary)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 6)
                        .background(Color(.secondarySystemFill), in: Capsule())
                        .buttonStyle(.plain)
                    }
                }

                if context == nil && loading {
                    DelayedLoadingView(active: true) {
                        reviewCardPlaceholder
                    }
                } else {
                    if let summary, summary.count > 0 {
                        RatingDistributionView(summary: summary)
                    }

                    if let featured, let context {
                        serverReviewCard(featured, composer: context.composer)
                    } else if !loading && errorMessage == nil && !hideWhenEmpty {
                        emptyReviewCard(
                            actionTitle: canWriteOwn ? bookDockText("写书评") : nil,
                            action: {
                                guard let context, let server, let versionID = context.composer.bookVersionId else { return }
                                editorMode = .server(versionID, context.composer, nil, server)
                            }
                        )
                    }
                }
            }
        }
    }

    private func emptyReviewCard(actionTitle: String?, action: @escaping () -> Void) -> some View {
        HStack(spacing: 12) {
            Text(bookDockText("还没有书评"))
                .font(.subheadline)
                .foregroundStyle(.secondary)

            Spacer(minLength: 8)

            if let actionTitle {
                Button(actionTitle, action: action)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.primary)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 7)
                    .background(Color(.tertiarySystemFill), in: Capsule())
                    .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 16)
        .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private func pickFeaturedReview(from reviews: [InstanceReview], own: InstanceReview?) -> InstanceReview? {
        guard !reviews.isEmpty else { return nil }
        if let own, !(own.body?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ?? true) {
            return own
        }
        let withBody = reviews.filter { !($0.body?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ?? true) }
        if let best = withBody.max(by: { lhs, rhs in
            if lhs.likeCount != rhs.likeCount { return lhs.likeCount < rhs.likeCount }
            return lhs.createdAt < rhs.createdAt
        }) {
            return best
        }
        return own ?? reviews.first
    }

    private var reviewCardPlaceholder: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                Circle()
                    .fill(Color(.tertiarySystemFill))
                    .frame(width: 24, height: 24)
                Text("读者昵称")
                    .font(.caption.weight(.medium))
                Spacer()
                Text("4.5")
                    .font(.caption)
            }
            Text("书评标题占位文案")
                .font(.subheadline.weight(.semibold))
            Text("这里是一段书评正文占位内容，用于在首次加载书评列表时保持柔和的骨架占位效果。")
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .lineLimit(2)
        }
        .padding(14)
        .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .skeletonPlaceholder()
    }

    private func serverReviewCard(_ review: InstanceReview, composer: InstanceReviewContext.Composer) -> some View {
        let excerpt = review.body.map {
            MarkdownBlockView.plainTextExcerpt($0, format: review.bodyFormat, maxLength: 220)
        } ?? ""

        return VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .center, spacing: 8) {
                NavigationLink {
                    AnyView(ProfileView(model: model, server: server, userID: review.author.id, initialAuthor: review.author))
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
                        if review.own, let versionID = composer.bookVersionId, let server {
                            Button(bookDockText("编辑")) {
                                editorMode = .server(versionID, composer, review, server)
                            }
                        }
                        if review.canDelete {
                            Button(bookDockText("删除"), role: .destructive) {
                                deletingServerReview = review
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
                DiscussionDetailView(target: .review(id: review.id), model: model, server: server)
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
                            .lineSpacing(4)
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
                        DiscussionDetailView(target: .review(id: review.id), model: model, server: server)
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
        .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private func openComposeEditor() {
        if let deviceBook = book.deviceBook {
            editorMode = .device(deviceBook.content, deviceReview)
            return
        }
        guard let context = resolvedServerContext, let server, server.account != nil,
              context.composer.eligible, let versionID = context.composer.bookVersionId else { return }
        editorMode = .server(versionID, context.composer, context.own, server)
    }

    private func reload(force: Bool = false) async {
        errorMessage = nil
        if let deviceBook = book.deviceBook {
            deviceReview = try? DeviceReadingRecords(content: deviceBook.content).review()
            return
        }
        guard let serverBook = book.serverBook, let server, let account = server.account else {
            serverContext = nil
            return
        }
        loading = resolvedServerContext == nil
        defer { loading = false }
        do {
            let loaded = try await server.cachedReviewContext(bookVersionID: serverBook.id, force: force)
            guard !Task.isCancelled, server.account == account else { return }
            serverContext = loaded
            accessDenied = false
        } catch {
            guard !Task.isCancelled, server.account == account, !BookDockServer.isCancellation(error) else { return }
            if let error = error as? ServerError, error.deniesAccess || error.httpStatus == 404 {
                serverContext = nil
                accessDenied = true
            }
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func deleteDeviceReview() {
        guard let deviceBook = book.deviceBook else { return }
        do {
            _ = try DeviceReadingRecords(content: deviceBook.content).saveReview(nil, expected: deviceReview)
            deviceReview = nil
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func deleteServerReview(_ review: InstanceReview) {
        guard let server else { return }
        Task { @MainActor in
            do {
                try await server.deleteReview(review.id)
                server.invalidateReviewContextCache()
                server.invalidateProfileCaches()
                await reload(force: true)
            } catch {
                if !BookDockServer.isCancellation(error) {
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
            }
        }
    }

    private func toggleLike(_ review: InstanceReview) {
        guard let server else { return }
        Task { @MainActor in
            do {
                try await server.setLiked(!review.liked, in: .review(review.id))
                server.invalidateReviewContextCache()
                await reload(force: true)
            } catch {
                if !BookDockServer.isCancellation(error) {
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
            }
        }
    }
}

#Preview("Review Section") {
    let author = InteractionAuthor(id: "u1", name: "林语堂", avatarKey: nil)
    let ownReview = InstanceReview(
        id: "r1",
        rating: 4.5,
        title: "冷峻而宏大的宇宙史诗",
        body: "黑暗森林法则的推演极具说服力，读完久久不能平静。",
        bodyFormat: .markdown,
        visibility: .shared,
        source: nil,
        privateLibraryBookId: nil,
        provenance: nil,
        author: author,
        own: true,
        canDelete: true,
        likeCount: 8,
        liked: true,
        commentCount: 3,
        createdAt: Int(Date().timeIntervalSince1970 * 1000) - 7200 * 1000,
        updatedAt: Int(Date().timeIntervalSince1970 * 1000) - 7200 * 1000,
        editedAt: nil,
        files: nil
    )
    let ctx = InstanceReviewContext(
        composer: .init(
            anchor: "source",
            eligible: true,
            sourceReadable: true,
            canPublishShared: true,
            defaultVisibility: .shared,
            existing: ownReview,
            bookVersionId: "bv1"
        ),
        own: ownReview,
        summary: .init(average: 4.6, count: 12, distribution: [
            .init(rating: 5.0, count: 7),
            .init(rating: 4.5, count: 3),
            .init(rating: 4.0, count: 1),
            .init(rating: 3.0, count: 1),
        ]),
        reviews: [ownReview]
    )
    let serverBook = ServerBook(id: "bv1", title: "三体Ⅱ·黑暗森林", format: "epub", revisionId: "r1", size: 1024)
    return NavigationStack {
        ScrollView {
            BookReviewSectionView(
                book: .server(serverBook, downloaded: false),
                server: nil,
                previewContext: ctx
            )
            .padding()
        }
    }
}
