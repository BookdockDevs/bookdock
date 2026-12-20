import Foundation

nonisolated enum ReviewBodyFormat: String, Codable, Sendable {
    case plain, markdown
}

struct ReviewDraft {
    var rating: Double?
    var title: String?
    var body: String?
    var bodyFormat: ReviewBodyFormat = .plain
    var visibility: ReaderVisibility = .private
    var attachmentDraftID: String?
    var imageIds: [String]? = nil

    func fields() throws -> [String: Any] {
        let title = title?.trimmingCharacters(in: .whitespacesAndNewlines)
        if let rating, !(0.5...5).contains(rating) || (rating * 2).rounded() != rating * 2 {
            throw ReaderServiceError.invalidInput
        }
        guard title?.utf16.count ?? 0 <= 200, body?.utf16.count ?? 0 <= 100_000,
              rating != nil || body?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false ||
                imageIds?.isEmpty == false else {
            throw ReaderServiceError.invalidInput
        }
        var fields: [String: Any] = ["rating": rating.map { $0 as Any } ?? NSNull(),
            "title": title.map { $0 as Any } ?? NSNull(), "body": body.map { $0 as Any } ?? NSNull(),
            "bodyFormat": bodyFormat.rawValue, "visibility": visibility.rawValue]
        fields["draftId"] = attachmentDraftID
        fields["imageIds"] = imageIds
        return fields
    }
}

struct DeviceBookReview: Codable, Equatable {
    let ratingHalves: Int?
    let title: String
    let body: String
    let bodyFormat: ReviewBodyFormat
    let createdAt: Int
    let updatedAt: Int

    var rating: Double? { ratingHalves.map { Double($0) / 2 } }
}

nonisolated struct InstanceReview: Decodable, Identifiable, Sendable {
    struct Source: Decodable, Sendable {
        let libraryId: String
        let libraryBookId: String
        let libraryName: String?
    }

    struct Provenance: Decodable, Sendable {
        let listingId: String?
        let bookVersionId: String?
        let revisionId: String?
        let versionName: String?
        let available: Bool
    }

    let id: String
    let rating: Double?
    let title: String?
    let body: String?
    let bodyFormat: ReviewBodyFormat
    let visibility: ReaderVisibility
    let source: Source?
    let privateLibraryBookId: String?
    let provenance: Provenance?
    let author: InteractionAuthor
    let own: Bool
    let canDelete: Bool
    let likeCount: Int
    let liked: Bool
    let commentCount: Int
    let createdAt: Int
    let updatedAt: Int
    let editedAt: Int?
    let files: [ReaderContentImage]?
}

struct InstanceReviewContext: Decodable {
    struct Composer: Decodable {
        let anchor: String?
        let eligible: Bool
        let sourceReadable: Bool
        let canPublishShared: Bool
        let defaultVisibility: ReaderVisibility
        let existing: InstanceReview?
        let bookVersionId: String?
    }

    struct Summary: Decodable {
        struct Bucket: Decodable {
            let rating: Double
            let count: Int
        }
        let average: Double?
        let count: Int
        let distribution: [Bucket]
    }

    let composer: Composer
    let own: InstanceReview?
    let summary: Summary?
    let reviews: [InstanceReview]
}

nonisolated struct MyInstanceReview: Decodable, Identifiable, Sendable {
    let review: InstanceReview
    let sourceStatus: String
    let workTitle: String?

    var id: String { review.id }
}

extension DeviceReadingRecords {
    func review() throws -> DeviceBookReview? { try load().review }

    @discardableResult
    func saveReview(_ draft: ReviewDraft?, expected: DeviceBookReview?) throws -> DeviceBookReview? {
        let review: DeviceBookReview?
        if let draft {
            guard draft.visibility == .private, draft.attachmentDraftID == nil, draft.imageIds?.isEmpty != false else { throw ReaderServiceError.invalidInput }
            _ = try draft.fields()
            let now = max(AutomaticReadingTimer.now, (expected?.updatedAt ?? 0) + 1)
            review = DeviceBookReview(ratingHalves: draft.rating.map { Int($0 * 2) },
                title: draft.title?.trimmingCharacters(in: .whitespacesAndNewlines) ?? "", body: draft.body ?? "",
                bodyFormat: draft.bodyFormat, createdAt: expected?.createdAt ?? now, updatedAt: now)
        } else { review = nil }
        return try apply(.review(review, expected: expected)).review
    }
}

extension BookDockServer {
    func reviewContext(bookVersionID: String) async throws -> InstanceReviewContext {
        try await interactionRead(["reviews", "by-book", bookVersionID])
    }

    func reviewContext(libraryID: String, libraryBookID: String) async throws -> InstanceReviewContext {
        try await interactionRead(["reviews", "work"], query: [
            URLQueryItem(name: "libraryId", value: libraryID), URLQueryItem(name: "libraryBookId", value: libraryBookID)
        ])
    }

    func myReviews(page: Int = 1) async throws -> InteractionPage<MyInstanceReview> {
        try await interactionRead(["reviews", "mine"], query: [URLQueryItem(name: "page", value: String(page))])
    }

    func reviewDiscussion(_ id: String) async throws -> InteractionDiscussion<InstanceReview> {
        try await interactionRead(["reviews", id])
    }

    func createReview(_ draft: ReviewDraft, bookVersionID: String) async throws -> InstanceReview {
        var fields = try reviewFields(draft)
        fields["bookVersionId"] = bookVersionID
        return try await interactionWrite("POST", ["reviews"], fields)
    }

    func createReview(_ draft: ReviewDraft, libraryID: String, libraryBookID: String) async throws -> InstanceReview {
        guard let account else { throw ServerError.status(401) }
        let context = try await reviewContext(libraryID: libraryID, libraryBookID: libraryBookID)
        guard self.account == account, let bookVersionID = context.composer.bookVersionId,
              context.composer.eligible else { throw ReaderServiceError.unavailable }
        return try await createReview(draft, bookVersionID: bookVersionID)
    }

    func editReview(_ id: String, draft: ReviewDraft, original: InstanceReview? = nil) async throws -> InstanceReview {
        guard let account else { throw ServerError.status(401) }
        let previous: InstanceReview
        if let original {
            guard original.id == id, original.own else { throw ReaderServiceError.invalidInput }
            previous = original
        } else {
            previous = try await reviewDiscussion(id).subject
        }
        guard self.account == account, !Task.isCancelled else { throw CancellationError() }
        return try await interactionWrite("PUT", ["reviews", id], reviewFields(draft, original: previous))
    }

    private func reviewFields(_ draft: ReviewDraft, original: InstanceReview? = nil) throws -> [String: Any] {
        var fields = try draft.fields()
        // The review API associates files through managed Markdown image references.
        fields.removeValue(forKey: "imageIds")
        let oldIDs = original?.files?.filter { $0.kind == "image" }.map(\.id) ?? []
        let imagePattern = #"!\[(?:\\.|[^\]\n])*\]\(<?/api/v1/content-files/(cfile_[A-Za-z0-9_-]{21})>?(?:[ \t]+["'][^\n]*?["'])?\)"#
        let regex = try NSRegularExpression(pattern: imagePattern)
        var body = draft.body ?? ""
        let matches = regex.matches(in: body, range: NSRange(body.startIndex..., in: body))
        let currentIDs = matches.compactMap { match in Range(match.range(at: 1), in: body).map { String(body[$0]) } }
        var seen = Set<String>()
        let desired = draft.imageIds ?? (currentIDs + oldIDs).filter { seen.insert($0).inserted }
        guard desired.count <= 100, desired.allSatisfy({ $0.range(of: #"^cfile_[A-Za-z0-9_-]{21}$"#, options: .regularExpression) != nil }) else {
            throw ReaderServiceError.invalidInput
        }
        guard !desired.isEmpty || draft.imageIds != nil else { return fields }
        let wanted = Set(desired)
        for match in matches.reversed() {
            guard let id = Range(match.range(at: 1), in: body), !wanted.contains(String(body[id])),
                  let range = Range(match.range, in: body) else { continue }
            body.removeSubrange(range)
        }
        var present = Set(currentIDs)
        for id in desired where present.insert(id).inserted {
            body += (body.isEmpty ? "" : "\n\n") + "![](/api/v1/content-files/\(id))"
        }
        guard body.utf16.count <= 100_000,
              draft.rating != nil || !body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw ReaderServiceError.invalidInput
        }
        fields["body"] = body
        if !desired.isEmpty { fields["bodyFormat"] = ReviewBodyFormat.markdown.rawValue }
        return fields
    }

    func deleteReview(_ id: String) async throws { try await interactionDelete(["reviews", id]) }
}
