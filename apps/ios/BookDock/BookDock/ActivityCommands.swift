import Foundation

enum PersonalActivityFilter: String, CaseIterable, Identifiable, Hashable {
    case all
    case idea
    case review

    var id: String { rawValue }

    var label: String {
        switch self {
        case .all: return bookDockText("全部")
        case .idea: return bookDockText("想法")
        case .review: return bookDockText("书评")
        }
    }
}

enum LibraryActivityFilter: String, CaseIterable, Identifiable, Hashable {
    case all
    case idea
    case review
    case catalog
    case management

    var id: String { rawValue }

    var label: String {
        switch self {
        case .all: return bookDockText("全部")
        case .idea: return bookDockText("想法")
        case .review: return bookDockText("书评")
        case .catalog: return bookDockText("更新")
        case .management: return bookDockText("管理")
        }
    }

    static func available(canManage: Bool) -> [LibraryActivityFilter] {
        canManage ? allCases : [.all, .idea, .review, .catalog]
    }
}

struct ActivityActor: Decodable, Sendable, Hashable {
    let id: String?
    let name: String
    let avatarKey: String?

    var hasNavigableProfile: Bool {
        guard let id, !id.isEmpty else { return false }
        return name != "账号不可用" && name != "Deleted user"
    }
}

struct ActivityItem: Decodable, Identifiable, Sendable {
    struct IdeaTarget: Decodable, Sendable {
        let ideaId: String
        let libraryBookVersionId: String?
        let bookVersionId: String?
        let revisionId: String?
    }

    struct IdeaContent: Decodable, Sendable {
        let workTitle: String
        let libraryName: String?
        let excerpt: String
        let chapter: String?
    }

    struct ReviewTarget: Decodable, Sendable {
        let reviewId: String
        let libraryBookId: String?
        let bookVersionId: String?
    }

    struct ReviewContent: Decodable, Sendable {
        let workTitle: String
        let libraryName: String?
        let title: String?
        let excerpt: String
        let ratingHalves: Int?

        var rating: Double? { ratingHalves.map { Double($0) / 2.0 } }
    }

    struct CatalogTarget: Decodable, Sendable {
        let workId: String
        let versionId: String?
    }

    struct CatalogContent: Decodable, Sendable {
        let workTitle: String
        let objectLabel: String?
        let bookVersionId: String?
    }

    struct CatalogGroupPreview: Decodable, Sendable {
        let workId: String
        let versionId: String?
        let workTitle: String
        let objectLabel: String?
        let bookVersionId: String?
    }

    struct ManagementTarget: Decodable, Sendable {
        let kind: String
        let id: String
        let workId: String?
        let versionId: String?
        let authorId: String?
    }

    struct ManagementContent: Decodable, Sendable {
        let workTitle: String?
        let objectLabel: String?
    }

    struct ManagementGroupPreview: Decodable, Sendable {
        let targetKind: String
        let targetId: String
        let workTitle: String?
        let objectLabel: String?
    }

    enum Payload: Sendable {
        case idea(target: IdeaTarget, content: IdeaContent)
        case review(target: ReviewTarget, content: ReviewContent)
        case catalog(target: CatalogTarget, content: CatalogContent)
        case catalogGroup(count: Int, preview: [CatalogGroupPreview])
        case management(target: ManagementTarget, content: ManagementContent)
        case managementGroup(count: Int, preview: [ManagementGroupPreview])
        case other
    }

    let eventId: String
    let kind: String
    let eventType: String
    let occurredAt: Int
    let actor: ActivityActor
    let visibility: String?
    let libraryId: String?
    let operationId: String?
    let payload: Payload

    var id: String { eventId }

    private enum CodingKeys: String, CodingKey {
        case eventId, kind, eventType, occurredAt, actor, visibility, libraryId, operationId, target, content, count, preview
    }

    init(
        eventId: String,
        kind: String,
        eventType: String,
        occurredAt: Int,
        actor: ActivityActor,
        visibility: String?,
        libraryId: String?,
        operationId: String? = nil,
        payload: Payload
    ) {
        self.eventId = eventId
        self.kind = kind
        self.eventType = eventType
        self.occurredAt = occurredAt
        self.actor = actor
        self.visibility = visibility
        self.libraryId = libraryId
        self.operationId = operationId
        self.payload = payload
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        eventId = try c.decode(String.self, forKey: .eventId)
        kind = try c.decode(String.self, forKey: .kind)
        eventType = try c.decode(String.self, forKey: .eventType)
        occurredAt = try c.decode(Int.self, forKey: .occurredAt)
        actor = try c.decode(ActivityActor.self, forKey: .actor)
        visibility = try c.decodeIfPresent(String.self, forKey: .visibility)
        libraryId = try c.decodeIfPresent(String.self, forKey: .libraryId)
        operationId = try c.decodeIfPresent(String.self, forKey: .operationId)
        switch kind {
        case "idea":
            let target = try c.decode(IdeaTarget.self, forKey: .target)
            let content = try c.decode(IdeaContent.self, forKey: .content)
            payload = .idea(target: target, content: content)
        case "review":
            let target = try c.decode(ReviewTarget.self, forKey: .target)
            let content = try c.decode(ReviewContent.self, forKey: .content)
            payload = .review(target: target, content: content)
        case "catalog":
            let target = try c.decode(CatalogTarget.self, forKey: .target)
            let content = try c.decode(CatalogContent.self, forKey: .content)
            payload = .catalog(target: target, content: content)
        case "catalog-group":
            let count = try c.decode(Int.self, forKey: .count)
            let preview = try c.decodeIfPresent([CatalogGroupPreview].self, forKey: .preview) ?? []
            payload = .catalogGroup(count: count, preview: preview)
        case "management":
            let target = try c.decode(ManagementTarget.self, forKey: .target)
            let content = try c.decode(ManagementContent.self, forKey: .content)
            payload = .management(target: target, content: content)
        case "management-group":
            let count = try c.decode(Int.self, forKey: .count)
            let preview = try c.decodeIfPresent([ManagementGroupPreview].self, forKey: .preview) ?? []
            payload = .managementGroup(count: count, preview: preview)
        default:
            payload = .other
        }
    }
}

struct ActivityPage: Decodable, Sendable {
    let items: [ActivityItem]
    let nextCursor: String?
    let canManage: Bool?
    let groupEventId: String?

    init(items: [ActivityItem], nextCursor: String?, canManage: Bool?, groupEventId: String? = nil) {
        self.items = items
        self.nextCursor = nextCursor
        self.canManage = canManage
        self.groupEventId = groupEventId
    }
}

extension BookDockServer {
    func personalActivity(
        userID: String?,
        type: PersonalActivityFilter = .all,
        cursor: String? = nil,
        limit: Int = 20
    ) async throws -> ActivityPage {
        var query = [
            URLQueryItem(name: "scope", value: "personal"),
            URLQueryItem(name: "type", value: type.rawValue),
            URLQueryItem(name: "limit", value: String(limit)),
        ]
        if let userID, !userID.isEmpty {
            query.append(URLQueryItem(name: "userId", value: userID))
        }
        if let cursor, !cursor.isEmpty {
            query.append(URLQueryItem(name: "cursor", value: cursor))
        }
        return try await interactionRead(["activity"], query: query)
    }

    func libraryActivity(
        libraryID: String,
        type: LibraryActivityFilter = .all,
        cursor: String? = nil,
        groupEventID: String? = nil,
        limit: Int = 20
    ) async throws -> ActivityPage {
        var query = [
            URLQueryItem(name: "scope", value: "library"),
            URLQueryItem(name: "libraryId", value: libraryID),
            URLQueryItem(name: "type", value: type.rawValue),
            URLQueryItem(name: "limit", value: String(limit)),
        ]
        if let cursor, !cursor.isEmpty {
            query.append(URLQueryItem(name: "cursor", value: cursor))
        }
        if let groupEventID, !groupEventID.isEmpty {
            query.append(URLQueryItem(name: "groupEventId", value: groupEventID))
        }
        return try await interactionRead(["activity"], query: query)
    }
}
