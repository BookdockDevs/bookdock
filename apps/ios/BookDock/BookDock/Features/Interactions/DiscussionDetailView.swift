import SwiftUI
import UIKit

struct DiscussionPreviewData {
    enum Subject {
        case review(InstanceReview)
        case idea(ReaderIdea)
    }

    let subject: Subject
    let comments: [InteractionComment]
    let likers: [InteractionAuthor]
}

struct DiscussionDetailView: View {
    enum Tab: String, CaseIterable, Identifiable {
        case comments, likes
        var id: String { rawValue }
    }

    enum SubjectTarget {
        case review(id: String)
        case idea(id: String, revisionID: String?)
        case localIdea(ReaderMark)

        var discussionTarget: DiscussionTarget? {
            switch self {
            case let .review(id): return .review(id)
            case let .idea(id, _): return .idea(id)
            case .localIdea: return nil
            }
        }
    }

    let target: SubjectTarget
    let server: BookDockServer?
    var focusCommentID: String? = nil
    var initialTab: Tab = .comments
    var annotationCommands: AnnotationCommands? = nil
    var onEditIdea: (() -> Void)? = nil
    var onShareIdea: (() -> Void)? = nil
    var onDeleteIdea: (() -> Void)? = nil
    private let previewData: DiscussionPreviewData?

    @Environment(\.dismiss) private var dismiss
    @State private var selectedTab: Tab
    @State private var review: InstanceReview?
    @State private var idea: ReaderIdea?
    @State private var localMark: ReaderMark?
    @State private var comments: [InteractionComment] = []
    @State private var likers: [InteractionAuthor] = []
    @State private var loading = false
    @State private var errorMessage: String?
    @State private var mutating = false

    @State private var editingReviewTarget: ReviewEditTarget?
    @State private var confirmingDeleteReview = false

    private struct ReviewEditTarget: Identifiable {
        let id: String
        let bookVersionID: String
        let composer: InstanceReviewContext.Composer
        let existing: InstanceReview
        let server: BookDockServer
    }

    @State private var inputText = ""
    @State private var replyToComment: InteractionComment?
    @State private var editingComment: InteractionComment?
    @State private var deletingComment: InteractionComment?
    @State private var pendingRequestID = UUID().uuidString
    @State private var ideaImages: [String: UIImage] = [:]
    @State private var lightboxImage: LightboxImageItem?

    init(
        target: SubjectTarget,
        server: BookDockServer?,
        focusCommentID: String? = nil,
        initialTab: Tab = .comments,
        annotationCommands: AnnotationCommands? = nil,
        onEditIdea: (() -> Void)? = nil,
        onShareIdea: (() -> Void)? = nil,
        onDeleteIdea: (() -> Void)? = nil,
        previewData: DiscussionPreviewData? = nil
    ) {
        self.target = target
        self.server = server
        self.focusCommentID = focusCommentID
        self.initialTab = initialTab
        self.annotationCommands = annotationCommands
        self.onEditIdea = onEditIdea
        self.onShareIdea = onShareIdea
        self.onDeleteIdea = onDeleteIdea
        self.previewData = previewData
        _selectedTab = State(initialValue: initialTab)
        if case let .localIdea(mark) = target {
            _localMark = State(initialValue: mark)
        }
        if let previewData {
            switch previewData.subject {
            case let .review(item): _review = State(initialValue: item)
            case let .idea(item): _idea = State(initialValue: item)
            }
            _comments = State(initialValue: previewData.comments)
            _likers = State(initialValue: previewData.likers)
        }
    }

    private var hostAuthorID: String? {
        review?.author.id ?? idea?.author.id
    }

    private var commentCount: Int {
        review?.commentCount ?? idea?.commentCount ?? comments.count
    }

    private var likeCount: Int {
        review?.likeCount ?? idea?.likeCount ?? likers.count
    }

    private var isLiked: Bool {
        review?.liked ?? idea?.liked ?? false
    }

    private var isSharedSubject: Bool {
        if let review { return review.visibility == .shared }
        if let idea { return idea.annotation.visibility == .shared }
        return false
    }

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    if let review {
                        reviewSubjectHeader(review)
                    } else if let idea {
                        ideaSubjectHeader(idea)
                    } else if let localMark {
                        localIdeaSubjectHeader(localMark)
                    } else if loading {
                        DelayedLoadingView(active: true) {
                            VStack(alignment: .leading, spacing: 16) {
                                VStack(alignment: .leading, spacing: 10) {
                                    HStack(spacing: 8) {
                                        Circle()
                                            .fill(Color(.tertiarySystemFill))
                                            .frame(width: 28, height: 28)
                                        Text("读者昵称")
                                            .font(.subheadline.weight(.medium))
                                        Spacer()
                                        Text("2小时前")
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                    }
                                    Text("讨论主题标题占位文案")
                                        .font(.headline)
                                    Text("这里是一段讨论正文占位内容，用于在首次加载讨论详情时维持稳定的卡片高度与视觉节奏。")
                                        .font(.subheadline)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(3)
                                }
                                .padding(14)
                                .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))

                                ForEach(0..<3, id: \.self) { _ in
                                    HStack(alignment: .top, spacing: 10) {
                                        Circle()
                                            .fill(Color(.tertiarySystemFill))
                                            .frame(width: 24, height: 24)
                                        VStack(alignment: .leading, spacing: 5) {
                                            Text("评论用户")
                                                .font(.caption.weight(.medium))
                                            Text("这是一条评论内容的占位文案。")
                                                .font(.subheadline)
                                                .foregroundStyle(.secondary)
                                        }
                                        Spacer()
                                    }
                                    .padding(.vertical, 4)
                                }
                            }
                            .skeletonPlaceholder()
                        }
                    } else if let errorMessage {
                        ContentUnavailableView {
                            Label(bookDockText("加载失败"), systemImage: "exclamationmark.triangle")
                        } description: {
                            Text(errorMessage)
                        } actions: {
                            Button(bookDockText("重试")) {
                                Task { await reload() }
                            }
                            .buttonStyle(.bordered)
                        }
                        .padding(.top, 36)
                    }

                    if isSharedSubject {
                        Picker("", selection: $selectedTab) {
                            Text("\(bookDockText("评论")) \(commentCount)").tag(Tab.comments)
                            Text("\(bookDockText("赞")) \(likeCount)").tag(Tab.likes)
                        }
                        .pickerStyle(.segmented)

                        if selectedTab == .comments {
                            commentsList
                        } else {
                            likesList
                        }
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 14)
            }
            .scrollDismissesKeyboard(.interactively)
            .onChange(of: comments.count) { _, _ in
                if let focusCommentID, comments.contains(where: { $0.id == focusCommentID }) {
                    withAnimation {
                        proxy.scrollTo(focusCommentID, anchor: .center)
                    }
                }
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if server != nil && selectedTab == .comments && isSharedSubject {
                composerBar
            }
        }
        .navigationTitle(review != nil ? bookDockText("书评详情") : bookDockText("想法详情"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(.hidden, for: .tabBar)
        .tint(.primary)
        .toolbar {
            if (localMark != nil || idea?.own == true),
               (onEditIdea != nil || onShareIdea != nil || onDeleteIdea != nil) {
                ToolbarItemGroup(placement: .topBarTrailing) {
                    if let onEditIdea {
                        Button(bookDockText("编辑"), action: onEditIdea)
                    }
                    if onShareIdea != nil || onDeleteIdea != nil {
                        Menu {
                            if let onShareIdea {
                                Button {
                                    onShareIdea()
                                } label: {
                                    Label(bookDockText("分享"), systemImage: "square.and.arrow.up")
                                }
                            }
                            if let onDeleteIdea {
                                Button(role: .destructive) {
                                    onDeleteIdea()
                                } label: {
                                    Label(bookDockText("删除"), systemImage: "trash")
                                }
                            }
                        } label: {
                            Image(systemName: "ellipsis.circle")
                        }
                    }
                }
            } else if let review, server != nil, review.own || review.canDelete {
                ToolbarItemGroup(placement: .topBarTrailing) {
                    if review.own {
                        Button(bookDockText("编辑")) {
                            openReviewEditor(for: review)
                        }
                    }
                    if review.canDelete {
                        Menu {
                            Button(role: .destructive) {
                                confirmingDeleteReview = true
                            } label: {
                                Label(bookDockText("删除书评"), systemImage: "trash")
                            }
                        } label: {
                            Image(systemName: "ellipsis.circle")
                        }
                    }
                }
            }
        }
        .sheet(item: $editingReviewTarget) { target in
            BookReviewEditorSheet(mode: .server(
                bookVersionID: target.bookVersionID,
                composer: target.composer,
                existing: target.existing,
                server: target.server
            )) {
                target.server.invalidateReviewContextCache()
                target.server.invalidateProfileCaches()
                await reload()
            }
        }
        .alert(bookDockText("删除书评？"), isPresented: $confirmingDeleteReview) {
            Button(bookDockText("删除"), role: .destructive) {
                deleteCurrentReview()
            }
            Button(bookDockText("取消"), role: .cancel) {}
        }
        .task {
            guard previewData == nil else { return }
            await reload()
        }
        .fullScreenCover(item: $lightboxImage) { item in
            ContentImageLightboxView(image: item.image)
        }
        .alert(
            bookDockText("删除评论？"),
            isPresented: Binding(
                get: { deletingComment != nil },
                set: { if !$0 { deletingComment = nil } }
            )
        ) {
            Button(bookDockText("删除"), role: .destructive) {
                if let targetComment = deletingComment {
                    deletingComment = nil
                    deleteComment(targetComment)
                }
            }
            Button(bookDockText("取消"), role: .cancel) {
                deletingComment = nil
            }
        }
    }

    private func reviewSubjectHeader(_ item: InstanceReview) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 8) {
                NavigationLink {
                    AnyView(ProfileView(server: server, userID: item.author.id, initialAuthor: item.author))
                } label: {
                    HStack(spacing: 8) {
                        UserAvatarView(
                            avatarKey: item.author.avatarKey,
                            name: item.author.name,
                            server: server,
                            size: 32
                        )
                        Text(item.author.name)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.primary)
                    }
                }
                .buttonStyle(.plain)

                if item.own {
                    badgeText(bookDockText("我"))
                }
                if item.visibility == .private {
                    Image(systemName: "lock.fill")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }

                Spacer()

                if let rating = item.rating {
                    StarRatingView(rating: rating, starSize: 14)
                }
            }

            if let title = item.title, !title.isEmpty {
                Text(title)
                    .font(.title3.weight(.bold))
                    .foregroundStyle(.primary)
            }

            if let body = item.body, !body.isEmpty {
                renderedMarkdown(body, format: item.bodyFormat)
                    .textSelection(.enabled)
            }

            subjectFooterBar(createdAt: item.createdAt, editedAt: item.editedAt)
        }
        .padding(14)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private func localIdeaSubjectHeader(_ mark: ReaderMark) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            if let chapter = mark.chapter, !chapter.isEmpty {
                Text(chapter)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.secondary)
            }
            ideaAnnotationBody(mark)
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private func ideaSubjectHeader(_ item: ReaderIdea) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 8) {
                NavigationLink {
                    AnyView(ProfileView(server: server, userID: item.author.id, initialAuthor: item.author))
                } label: {
                    HStack(spacing: 8) {
                        UserAvatarView(
                            avatarKey: item.author.avatarKey,
                            name: item.author.name,
                            server: server,
                            size: 32
                        )
                        Text(item.author.name)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.primary)
                    }
                }
                .buttonStyle(.plain)

                if item.own {
                    badgeText(bookDockText("我"))
                }
                if item.annotation.visibility == .private {
                    Image(systemName: "lock.fill")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }

                Spacer()
            }

            ideaAnnotationBody(item.annotation)
        }
        .padding(14)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    @ViewBuilder
    private func ideaAnnotationBody(_ mark: ReaderMark) -> some View {
        if !mark.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            HStack(alignment: .top, spacing: 8) {
                RoundedRectangle(cornerRadius: 1.5, style: .continuous)
                    .fill(Color.secondary.opacity(0.4))
                    .frame(width: 2.5)
                Text(mark.text.trimmingCharacters(in: .whitespacesAndNewlines))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
        }

        if let note = mark.note?.trimmingCharacters(in: .whitespacesAndNewlines), !note.isEmpty {
            Text(note)
                .font(.body)
                .foregroundStyle(.primary)
                .textSelection(.enabled)
        }

        if let imgs = mark.images, !imgs.isEmpty {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(imgs) { img in
                        Button {
                            if let uiImage = ideaImages[img.id] {
                                lightboxImage = LightboxImageItem(id: img.id, image: uiImage)
                            }
                        } label: {
                            Group {
                                    if let uiImage = ideaImages[img.id] {
                                        Image(uiImage: uiImage)
                                            .resizable()
                                            .scaledToFill()
                                    } else {
                                        ZStack {
                                            Color(.tertiarySystemFill)
                                            ProgressView().controlSize(.small)
                                        }
                                    }
                                }
                                .frame(width: 68, height: 68)
                                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                            }
                            .buttonStyle(.plain)
                            .task(id: img.id) {
                                await loadIdeaImage(img)
                            }
                        }
                    }
                }
            }

        subjectFooterBar(createdAt: mark.createdAt, editedAt: mark.updatedAt)
    }

    private func subjectFooterBar(createdAt: Int?, editedAt: Int?) -> some View {
        HStack {
            if let createdAt {
                Text(formatTimestamp(createdAt))
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            if editedAt != nil && editedAt != createdAt {
                Text("· \(bookDockText("已编辑"))")
                    .font(.caption)
                    .foregroundStyle(.tertiary)
            }

            Spacer()

            if isSharedSubject {
                Button {
                    toggleSubjectLike()
                } label: {
                    HStack(spacing: 4) {
                        Image(systemName: isLiked ? "heart.fill" : "heart")
                            .foregroundStyle(isLiked ? .red : .secondary)
                        Text("\(likeCount)")
                            .font(.caption.monospacedDigit())
                            .foregroundStyle(.secondary)
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(Color(.tertiarySystemFill), in: Capsule())
                }
                .buttonStyle(.plain)
                .disabled(server == nil || mutating)
            }
        }
    }

    @ViewBuilder
    private var commentsList: some View {
        if comments.isEmpty {
            Text(bookDockText("还没有评论"))
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 28)
        } else {
            LazyVStack(spacing: 10) {
                ForEach(comments) { comment in
                    commentRow(comment)
                        .id(comment.id)
                }
            }
        }
    }

    private func commentRow(_ comment: InteractionComment) -> some View {
        let isFocused = focusCommentID == comment.id
        return VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 8) {
                NavigationLink {
                    AnyView(ProfileView(server: server, userID: comment.author.id, initialAuthor: comment.author))
                } label: {
                    HStack(spacing: 6) {
                        UserAvatarView(
                            avatarKey: comment.author.avatarKey,
                            name: comment.author.name,
                            server: server,
                            size: 24
                        )
                        Text(comment.author.name)
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.primary)
                    }
                }
                .buttonStyle(.plain)

                if comment.author.id == hostAuthorID {
                    badgeText(bookDockText("作者"))
                }

                Spacer()

                if comment.deletedAt == nil {
                    Button {
                        toggleCommentLike(comment)
                    } label: {
                        HStack(spacing: 3) {
                            Image(systemName: comment.liked ? "heart.fill" : "heart")
                                .font(.caption)
                                .foregroundStyle(comment.liked ? .red : .secondary)
                            if comment.likeCount > 0 {
                                Text("\(comment.likeCount)")
                                    .font(.caption2.monospacedDigit())
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                    .buttonStyle(.plain)
                    .disabled(server == nil || mutating)
                }
            }

            if comment.deletedAt != nil {
                Text(bookDockText("评论已删除"))
                    .font(.subheadline)
                    .foregroundStyle(.tertiary)
                    .italic()
            } else {
                VStack(alignment: .leading, spacing: 4) {
                    if let replyToName = comment.replyToName, !replyToName.isEmpty {
                        Text("\(bookDockText("回复")) @\(replyToName)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    Text(comment.body ?? "")
                        .font(.subheadline)
                        .foregroundStyle(.primary)
                        .textSelection(.enabled)
                }
            }

            HStack(spacing: 8) {
                Text(formatTimestamp(comment.createdAt))
                    .font(.caption2)
                    .foregroundStyle(.tertiary)
                if comment.editedAt != nil {
                    Text(bookDockText("已编辑"))
                        .font(.caption2)
                        .foregroundStyle(.tertiary)
                }
            }
        }
        .padding(12)
        .background(
            isFocused ? Color.primary.opacity(0.06) : Color(.secondarySystemGroupedBackground),
            in: RoundedRectangle(cornerRadius: 12, style: .continuous)
        )
        .contextMenu {
            if comment.deletedAt == nil {
                if server != nil {
                    Button {
                        editingComment = nil
                        replyToComment = comment
                        pendingRequestID = UUID().uuidString
                    } label: {
                        Label(bookDockText("回复"), systemImage: "arrowshape.turn.up.left")
                    }
                }

                if let body = comment.body, !body.isEmpty {
                    Button {
                        UIPasteboard.general.string = body
                    } label: {
                        Label(bookDockText("复制"), systemImage: "doc.on.doc")
                    }
                }

                if comment.own, server != nil {
                    Button {
                        replyToComment = nil
                        editingComment = comment
                        inputText = comment.body ?? ""
                    } label: {
                        Label(bookDockText("编辑"), systemImage: "pencil")
                    }
                }

                if comment.canDelete, server != nil {
                    Divider()
                    Button(role: .destructive) {
                        deletingComment = comment
                    } label: {
                        Label(bookDockText("删除"), systemImage: "trash")
                    }
                }
            }
        }
    }

    @ViewBuilder
    private var likesList: some View {
        if likers.isEmpty {
            Text(bookDockText("还没有人点赞"))
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 28)
        } else {
            LazyVStack(spacing: 8) {
                ForEach(likers) { liker in
                    NavigationLink {
                        AnyView(ProfileView(server: server, userID: liker.id, initialAuthor: liker))
                    } label: {
                        HStack(spacing: 10) {
                            UserAvatarView(
                                avatarKey: liker.avatarKey,
                                name: liker.name,
                                server: server,
                                size: 32
                            )
                            Text(liker.name)
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(.primary)
                            Spacer()
                            Image(systemName: "chevron.right")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(.tertiary)
                        }
                        .padding(12)
                        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }

    private var composerBar: some View {
        VStack(alignment: .leading, spacing: 6) {
            Divider()

            if let editingComment {
                HStack {
                    Text("\(bookDockText("编辑评论"))：\(editingComment.body ?? "")")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    Spacer()
                    Button {
                        self.editingComment = nil
                        inputText = ""
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 16)
            } else if let replyToComment {
                HStack {
                    Text("\(bookDockText("回复")) @\(replyToComment.author.name)")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    Spacer()
                    Button {
                        self.replyToComment = nil
                        pendingRequestID = UUID().uuidString
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 16)
            }

            if let errorMessage {
                Text(errorMessage)
                    .font(.caption)
                    .foregroundStyle(.red)
                    .padding(.horizontal, 16)
            }

            HStack(alignment: .bottom, spacing: 8) {
                TextField(bookDockText("写评论…"), text: $inputText, axis: .vertical)
                    .lineLimit(1...4)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 16, style: .continuous))

                Button {
                    submitComment()
                } label: {
                    Image(systemName: "arrow.up.circle.fill")
                        .font(.title2)
                        .foregroundStyle(inputText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || mutating ? Color.secondary.opacity(0.4) : Color.primary)
                        .frame(width: 34, height: 34)
                }
                .disabled(inputText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || mutating)
                .accessibilityLabel(bookDockText("发送"))
            }
            .padding(.horizontal, 16)
            .padding(.bottom, 10)
        }
        .background(.regularMaterial)
    }

    private func badgeText(_ text: String) -> some View {
        Text(text)
            .font(.caption2)
            .foregroundStyle(.secondary)
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .background(Color(.tertiarySystemFill), in: Capsule())
    }

    @ViewBuilder
    private func renderedMarkdown(_ body: String, format: ReviewBodyFormat) -> some View {
        if format == .markdown {
            MarkdownBlockView(content: body, bodyFont: .body, server: server)
        } else {
            Text(body)
                .font(.body)
                .foregroundStyle(.primary)
                .lineSpacing(5)
        }
    }

    private func formatTimestamp(_ ms: Int) -> String {
        RelativeTimeFormatting.relativeString(fromMs: ms)
    }

    private func reload() async {
        guard let server else { return }
        loading = true
        errorMessage = nil
        defer { loading = false }

        do {
            switch target {
            case let .review(id):
                let result = try await server.reviewDiscussion(id)
                review = result.subject
                comments = result.comments
                likers = result.likers
            case let .idea(id, revisionID):
                let result = try await server.ideaDiscussion(id, revisionID: revisionID)
                idea = result.subject
                comments = result.comments
                likers = result.likers
            case .localIdea:
                return
            }
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func loadIdeaImage(_ img: ReaderContentImage) async {
        guard ideaImages[img.id] == nil else { return }
        if let annotationCommands,
           let data = try? await annotationCommands.imageData(img, server: server),
           let uiImage = await DiskImageCache.decodeThumbnailAsync(data: data, maxPixelSize: 1200) {
            ideaImages[img.id] = uiImage
            return
        }
        if let server,
           let data = try? await server.contentImageData(img),
           let uiImage = await DiskImageCache.decodeThumbnailAsync(data: data, maxPixelSize: 1200) {
            ideaImages[img.id] = uiImage
        }
    }

    private func openReviewEditor(for item: InstanceReview) {
        guard let server else { return }
        let versionID = item.provenance?.bookVersionId ?? ""
        let canShare = item.source != nil
        let composer = InstanceReviewContext.Composer(
            anchor: canShare ? "source" : "private",
            eligible: true,
            sourceReadable: item.provenance?.available ?? false,
            canPublishShared: canShare,
            defaultVisibility: item.visibility,
            existing: item,
            bookVersionId: versionID.isEmpty ? nil : versionID
        )
        editingReviewTarget = ReviewEditTarget(
            id: item.id,
            bookVersionID: versionID,
            composer: composer,
            existing: item,
            server: server
        )
    }

    private func deleteCurrentReview() {
        guard let server, let review, !mutating else { return }
        mutating = true
        Task { @MainActor in
            defer { mutating = false }
            do {
                try await server.deleteReview(review.id)
                server.invalidateReviewContextCache()
                server.invalidateProfileCaches()
                dismiss()
            } catch {
                if !BookDockServer.isCancellation(error) {
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
            }
        }
    }

    private func toggleSubjectLike() {
        guard let server, let discussionTarget = target.discussionTarget, !mutating else { return }
        mutating = true
        Task { @MainActor in
            defer { mutating = false }
            do {
                try await server.setLiked(!isLiked, in: discussionTarget)
                await reload()
            } catch {
                if !BookDockServer.isCancellation(error) {
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
            }
        }
    }

    private func toggleCommentLike(_ comment: InteractionComment) {
        guard let server, let discussionTarget = target.discussionTarget, !mutating else { return }
        mutating = true
        Task { @MainActor in
            defer { mutating = false }
            do {
                try await server.setLiked(!comment.liked, in: discussionTarget, commentID: comment.id)
                await reload()
            } catch {
                if !BookDockServer.isCancellation(error) {
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
            }
        }
    }

    private func submitComment() {
        let trimmed = inputText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let server, let discussionTarget = target.discussionTarget, !trimmed.isEmpty, !mutating else { return }
        let previousInput = inputText
        inputText = ""
        mutating = true
        errorMessage = nil
        Task { @MainActor in
            defer { mutating = false }
            do {
                if let editingComment {
                    try await server.editComment(editingComment.id, in: discussionTarget, text: trimmed)
                    self.editingComment = nil
                } else {
                    _ = try await server.addComment(
                        to: discussionTarget,
                        text: trimmed,
                        replyTo: replyToComment?.id,
                        requestID: pendingRequestID
                    )
                    replyToComment = nil
                    pendingRequestID = UUID().uuidString
                }
                await reload()
            } catch {
                if inputText.isEmpty { inputText = previousInput }
                if !BookDockServer.isCancellation(error) {
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
            }
        }
    }

    private func deleteComment(_ comment: InteractionComment) {
        guard let server, let discussionTarget = target.discussionTarget, !mutating else { return }
        mutating = true
        Task { @MainActor in
            defer { mutating = false }
            do {
                try await server.deleteComment(comment.id, in: discussionTarget)
                await reload()
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }
}

private struct LightboxImageItem: Identifiable {
    let id: String
    let image: UIImage
}

#Preview("Discussion Detail - Review") {
    let author = InteractionAuthor(id: "u1", name: "林语堂", avatarKey: nil)
    let reader = InteractionAuthor(id: "u2", name: "周作人", avatarKey: nil)
    let review = InstanceReview(
        id: "r1",
        rating: 4.5,
        title: "黑暗森林的冷峻推演",
        body: "从社会学公理出发推导出的**宇宙生存法则**令人震撼，第二部后半程张力极强。",
        bodyFormat: .markdown,
        visibility: .shared,
        source: nil,
        privateLibraryBookId: nil,
        provenance: nil,
        author: author,
        own: true,
        canDelete: true,
        likeCount: 12,
        liked: true,
        commentCount: 2,
        createdAt: 1_700_000_000_000,
        updatedAt: 1_700_000_000_000,
        editedAt: nil,
        files: nil
    )
    let comments = [
        InteractionComment(
            id: "c1",
            parentId: nil,
            replyToId: nil,
            replyToName: nil,
            author: reader,
            body: "面壁者与破壁人的心理博弈写得太精彩了。",
            createdAt: 1_700_001_000_000,
            editedAt: nil,
            deletedAt: nil,
            own: false,
            canDelete: false,
            liked: true,
            likeCount: 3
        ),
        InteractionComment(
            id: "c2",
            parentId: "c1",
            replyToId: "c1",
            replyToName: "周作人",
            author: author,
            body: "是的，罗辑从逃避到承担的转变是全书的高光。",
            createdAt: 1_700_002_000_000,
            editedAt: nil,
            deletedAt: nil,
            own: true,
            canDelete: true,
            liked: false,
            likeCount: 1
        ),
    ]
    return NavigationStack {
        DiscussionDetailView(
            target: .review(id: "r1"),
            server: nil,
            previewData: DiscussionPreviewData(
                subject: .review(review),
                comments: comments,
                likers: [author, reader]
            )
        )
    }
}

#Preview("Discussion Detail - Idea") {
    let author = InteractionAuthor(id: "u1", name: "鲁迅", avatarKey: nil)
    let reader = InteractionAuthor(id: "u2", name: "周作人", avatarKey: nil)
    let idea = ReaderIdea(
        annotation: ReaderMark(
            id: "i1",
            type: .note,
            cfiRange: nil,
            cfiAnchor: nil,
            text: "弱小和无知不是生存的障碍，傲慢才是。",
            note: "这一句放在全书第三部回头看，几乎是整部三体文明兴衰的总注脚。",
            chapter: "第三部 · 死神永生",
            style: "highlight",
            color: "amber",
            revisionId: nil,
            locationAvailable: true,
            createdAt: 1_700_000_000_000,
            updatedAt: 1_700_000_000_000,
            visibility: .shared
        ),
        author: author,
        own: true,
        canDelete: true,
        liked: true,
        likeCount: 8,
        commentCount: 1,
        locationAvailable: true
    )
    let comments = [
        InteractionComment(
            id: "c1",
            parentId: nil,
            replyToId: nil,
            replyToName: nil,
            author: reader,
            body: "同感，掩体纪元那段把这种傲慢写透了。",
            createdAt: 1_700_001_000_000,
            editedAt: nil,
            deletedAt: nil,
            own: false,
            canDelete: false,
            liked: true,
            likeCount: 2
        ),
    ]
    return NavigationStack {
        DiscussionDetailView(
            target: .idea(id: "i1", revisionID: nil),
            server: nil,
            previewData: DiscussionPreviewData(
                subject: .idea(idea),
                comments: comments,
                likers: [author, reader]
            )
        )
    }
}
