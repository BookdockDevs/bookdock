import SwiftUI

struct BookReviewSectionView: View {
    let book: LibraryBookItem
    let server: BookDockServer?
    private let previewContext: InstanceReviewContext?

    @State private var deviceReview: DeviceBookReview?
    @State private var serverContext: InstanceReviewContext?
    @State private var loading = false
    @State private var editorMode: EditorTarget?
    @State private var deletingDeviceReview = false
    @State private var deletingServerReview: InstanceReview?
    @State private var expandedReviewIDs: Set<String> = []
    @State private var errorMessage: String?

    init(
        book: LibraryBookItem,
        server: BookDockServer?,
        previewContext: InstanceReviewContext? = nil
    ) {
        self.book = book
        self.server = server
        self.previewContext = previewContext
        if let previewContext {
            _serverContext = State(initialValue: previewContext)
        } else if let serverBook = book.serverBook, let server {
            _serverContext = State(initialValue: server.cachedReviewContext(bookVersionID: serverBook.id))
        } else {
            _serverContext = State(initialValue: nil)
        }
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
                Text(errorMessage)
                    .font(.caption)
                    .foregroundStyle(.red)
            }
        }
        .task(id: book.id) {
            guard previewContext == nil else { return }
            await reload()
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
        HStack {
            Text(bookDockText("书评"))
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(.secondary)

            Spacer()

            if deviceReview == nil {
                Button(bookDockText("写书评")) {
                    editorMode = .device(deviceBook.content, nil)
                }
                .font(.caption.weight(.medium))
                .buttonStyle(.bordered)
                .controlSize(.small)
            }
        }

        if let review = deviceReview {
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

                if !review.body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    Text(review.body)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .lineSpacing(4)
                }
            }
            .padding(14)
            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        } else {
            Text(bookDockText("还没有书评"))
                .font(.subheadline)
                .foregroundStyle(.secondary)
        }
    }

    @ViewBuilder
    private var serverSectionContent: some View {
        let context = previewContext ?? serverContext ?? book.serverBook.flatMap { server?.cachedReviewContext(bookVersionID: $0.id) }
        let summary = context?.summary
        let own = context?.own
        let others = context.map { ctx in
            own.map { o in ctx.reviews.filter { $0.id != o.id } } ?? ctx.reviews
        } ?? []

        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 8) {
                Text(bookDockText("书评"))
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.secondary)

                if let summary, summary.count > 0, let avg = summary.average {
                    StarRatingView(rating: (avg * 2).rounded() / 2, starSize: 13)
                    Text(String(format: "%.1f", avg))
                        .font(.caption.weight(.semibold).monospacedDigit())
                        .foregroundStyle(.primary)
                    Text("(\(summary.count))")
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                } else if summary == nil, let rating = own?.rating {
                    StarRatingView(rating: rating, starSize: 13)
                    Text(String(format: "%.1f", rating))
                        .font(.caption.weight(.semibold).monospacedDigit())
                        .foregroundStyle(.primary)
                }

                Spacer()

                if let context,
                   let server,
                   server.account != nil,
                   context.composer.eligible,
                   let versionID = context.composer.bookVersionId,
                   own == nil {
                    Button(bookDockText("写书评")) {
                        editorMode = .server(versionID, context.composer, nil, server)
                    }
                    .font(.caption.weight(.medium))
                    .buttonStyle(.bordered)
                    .controlSize(.small)
                }
            }

            if context == nil && loading {
                DelayedLoadingView(active: true) {
                    reviewCardPlaceholder
                }
            } else {
                if let own, let context {
                    serverReviewCard(own, composer: context.composer)
                }

                if !others.isEmpty, let context {
                    ForEach(others) { item in
                        serverReviewCard(item, composer: context.composer)
                    }
                } else if own == nil && !loading {
                    Text(bookDockText("还没有书评"))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
            }
        }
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
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .skeletonPlaceholder()
    }

    private func serverReviewCard(_ review: InstanceReview, composer: InstanceReviewContext.Composer) -> some View {
        let body = review.body?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let isLong = body.count > 220
        let isExpanded = expandedReviewIDs.contains(review.id)
        let displayedBody = (isLong && !isExpanded) ? String(body.prefix(220)) + "…" : body

        return VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 6) {
                Text(review.author.name)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.primary)

                if review.own {
                    Text(bookDockText("我"))
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(Color(.tertiarySystemFill), in: Capsule())
                }

                if review.visibility == .private {
                    Image(systemName: "lock.fill")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }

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
                DiscussionDetailView(target: .review(id: review.id), server: server)
            } label: {
                VStack(alignment: .leading, spacing: 6) {
                    if let title = review.title, !title.isEmpty {
                        Text(title)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.primary)
                            .multilineTextAlignment(.leading)
                    }

                    if !displayedBody.isEmpty {
                        Text(displayedBody)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .lineSpacing(4)
                            .multilineTextAlignment(.leading)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if isLong {
                Button(isExpanded ? bookDockText("收起") : bookDockText("展开")) {
                    if isExpanded {
                        expandedReviewIDs.remove(review.id)
                    } else {
                        expandedReviewIDs.insert(review.id)
                    }
                }
                .font(.caption.weight(.medium))
                .foregroundStyle(.secondary)
            }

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
        .padding(14)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private func reload(force: Bool = false) async {
        errorMessage = nil
        if let deviceBook = book.deviceBook {
            deviceReview = try? DeviceReadingRecords(content: deviceBook.content).review()
            return
        }
        guard let serverBook = book.serverBook, let server, server.account != nil else {
            serverContext = nil
            return
        }
        loading = serverContext == nil
        defer { loading = false }
        do {
            let loaded = try await server.cachedReviewContext(bookVersionID: serverBook.id, force: force)
            guard !Task.isCancelled else { return }
            serverContext = loaded
        } catch {
            guard !Task.isCancelled, !BookDockServer.isCancellation(error) else { return }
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
        createdAt: 1_700_000_000_000,
        updatedAt: 1_700_000_000_000,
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
        summary: .init(average: 4.5, count: 1, distribution: []),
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
