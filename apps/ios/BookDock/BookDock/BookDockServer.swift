import AVFoundation
import Foundation

nonisolated struct ServerBook: Codable, Identifiable, Hashable, Sendable {
    struct CatalogMetadata: Codable, Hashable {
        let bookmeta: DeviceBookMetadata?
    }
    struct BookSource: Codable, Hashable, Sendable {
        let libraryId: String
        let libraryBookVersionId: String?
        let libraryName: String?
    }
    let id: String
    let title: String
    let format: String
    let revisionId: String?
    let size: Int?
    var readStatus: ReaderReadStatus? = nil
    var author: String? = nil
    var coverKey: String? = nil
    var coverPaletteId: String? = nil
    var coverPaletteKey: String? = nil
    var progress: Double? = nil
    var lastReadAt: Int? = nil
    var createdAt: Int? = nil
    var shelfId: String? = nil
    var categoryPath: [String]? = nil
    var categoryName: String? = nil
    var tags: [String]? = nil
    var deletedAt: Int? = nil
    var sharedLibraryId: String? = nil
    var sharedLibraryBookId: String? = nil
    var sharedVersionLinkId: String? = nil
    var collected: Bool? = nil
    var ownsSource: Bool? = nil
    var sharedMetadata: DeviceBookMetadata? = nil
    var sharedWordCount: Int? = nil
    var kind: String? = nil
    var pinnedAt: Int? = nil
    var hidden: Bool? = nil
    var effectiveHidden: Bool? = nil
    var authors: [String]? = nil
    var meta: CatalogMetadata? = nil
    var source: BookSource? = nil

    var displayAuthor: String? {
        let list = (authors ?? sharedMetadata?.authors ?? meta?.bookmeta?.authors ?? [])
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        if !list.isEmpty { return list.joined(separator: " / ") }
        let trimmed = author?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return trimmed.isEmpty ? nil : trimmed
    }

    var readable: Bool { ["epub", "txt"].contains(format) }
    var ideaLibraryID: String? { source?.libraryId ?? sharedLibraryId }
    var ideaListingID: String? { source?.libraryBookVersionId ?? sharedVersionLinkId }
}

enum BookShareDuration: String, Codable, CaseIterable, Identifiable, Sendable {
    case hour = "1h"
    case day = "1d"
    case week = "7d"
    case month = "30d"
    case permanent = "permanent"

    var id: String { rawValue }

    var label: String {
        switch self {
        case .hour: return bookDockText("1 小时")
        case .day: return bookDockText("1 天")
        case .week: return bookDockText("7 天")
        case .month: return bookDockText("30 天")
        case .permanent: return bookDockText("永久")
        }
    }
}

struct BookShareLink: Codable, Equatable, Sendable {
    let url: String
    let duration: BookShareDuration
    let expiresAt: Int?
}

struct ServerBookDetail {
    let book: ServerBook
    let authors: [String]
    let metadata: DeviceBookMetadata
    let rawBookmeta: [String: Any]
    let wordCount: Int?
    let isCollectedShared: Bool
    let descriptionOverride: String?
    let descriptionOverridden: Bool
}

struct ServerLibrary: Codable, Identifiable, Hashable {
    let id: String
    var name: String
    let type: String
    var description: String? = nil
    var visibility: String? = nil
    var workCount: Int? = nil
    var memberCount: Int? = nil
    var ownerUsername: String? = nil
    var relation: String? = nil
    var updatedAt: Int? = nil

    var isJoined: Bool {
        relation == "owner" || relation == "admin" || relation == "member"
    }
}

struct LibraryInvitePreview: Decodable, Equatable, Sendable {
    let libraryId: String
    let name: String
    let description: String
    let relation: String
    let memberCount: Int
    let workCount: Int

    var isJoined: Bool {
        relation == "owner" || relation == "admin" || relation == "member"
    }
}

struct LibraryJoinReceipt: Decodable {
    let relation: String
}

struct LibraryInviteJoinReceipt: Decodable {
    let libraryId: String
    let relation: String
}

struct ServerShelf: Decodable, Identifiable, Hashable {
    let id: String
    let name: String
    var pinned: Bool = false
    var hidden: Bool = false
    var bookCount: Int = 0
    var createdAt: Int? = nil
    var updatedAt: Int? = nil

    private enum CodingKeys: String, CodingKey {
        case id, name, pinned, hidden, bookCount, createdAt, updatedAt
    }
}

extension ServerShelf {
    init(from decoder: Decoder) throws {
        let values = try decoder.container(keyedBy: CodingKeys.self)
        id = try values.decode(String.self, forKey: .id)
        name = try values.decode(String.self, forKey: .name)
        pinned = try values.decode(Bool.self, forKey: .pinned)
        hidden = try values.decode(Bool.self, forKey: .hidden)
        bookCount = try values.decodeIfPresent(Int.self, forKey: .bookCount) ?? 0
        createdAt = try values.decodeIfPresent(Int.self, forKey: .createdAt)
        updatedAt = try values.decodeIfPresent(Int.self, forKey: .updatedAt)
    }
}

struct ServerCategory: Decodable, Identifiable, Hashable {
    let id: String
    let path: [String]
    let name: String
    let parentId: String?
    var pinned: Bool = false
    var hidden: Bool = false
    var bookCount: Int = 0
    var subtreeBookCount: Int = 0
    var createdAt: Int? = nil
    var updatedAt: Int? = nil
}

struct ServerTag: Decodable, Identifiable, Hashable {
    let id: String
    let name: String
    var pinned: Bool = false
    var hidden: Bool = false
    var bookCount: Int = 0
    var createdAt: Int? = nil
    var updatedAt: Int? = nil
}

enum BookSortField: String, CaseIterable, Identifiable {
    case lastReadAt
    case createdAt
    case progress
    case title
    case author
    case size

    var id: String { rawValue }

    var label: String {
        switch self {
        case .lastReadAt: return bookDockText("最近阅读")
        case .createdAt: return bookDockText("添加时间")
        case .progress: return bookDockText("阅读进度")
        case .title: return bookDockText("书名")
        case .author: return bookDockText("作者")
        case .size: return bookDockText("文件大小")
        }
    }

    var defaultOrder: BookSortOrder {
        switch self {
        case .title, .author: return .asc
        case .lastReadAt, .createdAt, .progress, .size: return .desc
        }
    }

    static let personalFields: [BookSortField] = [.lastReadAt, .createdAt, .progress, .title, .author, .size]
    static let catalogFields: [BookSortField] = [.createdAt, .title, .author, .size]
}

enum BookSortOrder: String, CaseIterable {
    case asc
    case desc
}

nonisolated struct BookQueryFilter: Equatable {
    var search: String = ""
    var sortBy: BookSortField = .lastReadAt
    var sortOrder: BookSortOrder = .desc
    var shelfId: String? = nil
    var categoryPath: [String]? = nil
    var categoryDirectOnly = false
    var tag: String? = nil
    var format: String? = nil
    var readStatus: ReaderReadStatus? = nil
    var author: String? = nil
    var series: String? = nil
    var showHidden = false
}

final class BookDockServer {
    struct Account: Codable {
        let id: String
        let username: String?
        let role: String?
        let avatarKey: String?
        let bio: String?
    }

    struct Instance: Decodable {
        let uploadMaxBytes: Int?
        let allowUserUpload: Bool?
        let allowUserResourceUpload: Bool?
    }

    struct CatalogHome: Decodable {
        struct Books: Decodable { let data: [ServerBook] }
        let instance: Instance
        let session: Account
        let settings: Preferences
        let libraries: [ServerLibrary]
        let shelves: [ServerShelf]
        let categories: [ServerCategory]
        let tags: [ServerTag]
        let visibleCategories: [ServerCategory]
        let visibleTags: [ServerTag]
        let books: Books
        let recent: [ServerBook]
    }

    func catalogHome(showHidden: Bool, sortBy: BookSortField = .lastReadAt, sortOrder: BookSortOrder = .desc) async throws -> CatalogHome {
        guard let account else { throw ServerError.status(401) }
        if let until = catalogHomeUnavailableUntil, until > .now { throw ServerError.status(404) }
        do {
            let home: CatalogHome = try await get(["catalog", "home"], query: [
                URLQueryItem(name: "client", value: "ios"),
                URLQueryItem(name: "showHidden", value: showHidden ? "1" : "0"),
                URLQueryItem(name: "sortBy", value: sortBy.rawValue),
                URLQueryItem(name: "sortOrder", value: sortOrder.rawValue),
                URLQueryItem(name: "pageSize", value: "50"),
                URLQueryItem(name: "expectedUserId", value: account.id),
            ], priority: .foreground)
            guard self.account == account, home.session.id == account.id else { throw CancellationError() }
            catalogHomeUnavailableUntil = nil
            return home
        } catch let error as ServerError where error.httpStatus == 404 && error.code == nil {
            catalogHomeUnavailableUntil = .now.advanced(by: .seconds(60))
            throw error
        }
    }

    struct LibraryPreferences: Codable {
        var normalizeTitle: Bool?
    }

    struct ProfilePreferences: Codable, Equatable {
        var isPublic: Bool?
        var showStats: Bool?
        var showShowcase: Bool?
        var showPublicStats: Bool?
        var showPublicShowcase: Bool?
        var showPublicActivity: Bool?
    }

    struct Preferences: Codable {
        let library: LibraryPreferences?
        let trash: TrashPreferences?
        let profile: ProfilePreferences?
        let uploadMaxBytes: Int?
        var ttsEngine: InstanceSpeechConfiguration.Engine? = nil
        var ttsServiceId: String? = nil
        var ttsVoiceId: String? = nil
        var ttsRate: Double? = nil
        var ttsAutoNext: Bool? = nil
        var ttsFollow: Bool? = nil

        var ttsConfig: InstanceSpeechConfiguration {
            InstanceSpeechConfiguration(engine: ttsEngine ?? .system, serviceID: ttsServiceId,
                                        voiceID: ttsVoiceId, rate: ttsRate ?? 1, autoNext: ttsAutoNext ?? true)
        }
    }

    struct TrashPreferences: Codable {
        let enabled: Bool?
        var autoCleanDays: Int? = nil
        var maxTrashBytes: Int? = nil
    }
    struct Information: Decodable { let version: String }
    struct ReadingSummaryScope: Codable {
        let totalSeconds: Int
        let totalBooks: Int
        let totalDays: Int
        let longestStreak: Int
        var finishedBooks: Int? = nil
        var totalWordsRead: Int? = nil
        var undatedDurationSeconds: Int? = nil
        var referenceDurationSeconds: Int? = nil
        var wordState: String? = nil
        var wordsPartial: Bool? = nil

        init(
            totalSeconds: Int,
            totalBooks: Int,
            totalDays: Int,
            longestStreak: Int,
            finishedBooks: Int? = nil,
            totalWordsRead: Int? = nil,
            undatedDurationSeconds: Int? = nil,
            referenceDurationSeconds: Int? = nil,
            wordState: String? = nil
        ) {
            self.totalSeconds = totalSeconds
            self.totalBooks = totalBooks
            self.totalDays = totalDays
            self.longestStreak = longestStreak
            self.finishedBooks = finishedBooks
            self.totalWordsRead = totalWordsRead
            self.undatedDurationSeconds = undatedDurationSeconds
            self.referenceDurationSeconds = referenceDurationSeconds
            self.wordState = wordState
        }

        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            totalSeconds = try c.decodeRoundedInt(forKey: .totalSeconds)
            totalBooks = try c.decodeRoundedInt(forKey: .totalBooks)
            totalDays = try c.decodeRoundedInt(forKey: .totalDays)
            longestStreak = try c.decodeRoundedInt(forKey: .longestStreak)
            finishedBooks = try c.decodeRoundedIntIfPresent(forKey: .finishedBooks)
            totalWordsRead = try c.decodeRoundedIntIfPresent(forKey: .totalWordsRead)
            undatedDurationSeconds = try c.decodeRoundedIntIfPresent(forKey: .undatedDurationSeconds)
            referenceDurationSeconds = try c.decodeRoundedIntIfPresent(forKey: .referenceDurationSeconds)
            wordState = try c.decodeIfPresent(String.self, forKey: .wordState)
            wordsPartial = try c.decodeIfPresent(Bool.self, forKey: .wordsPartial)
        }
    }
    struct ReadingSummary: Codable {
        let totalSeconds: Int
        let todaySeconds: Int
        let totalBooks: Int
        var totalDays: Int? = nil
        var currentStreak: Int? = nil
        var longestStreak: Int? = nil
        var weekSeconds: Int? = nil
        var prevWeekSeconds: Int? = nil
        var totalWordsRead: Int? = nil
        var firstRecordedDate: String? = nil
        var scope: ReadingSummaryScope? = nil
        var wordState: String? = nil
        var undatedDurationSeconds: Int? = nil
        var referenceDurationSeconds: Int? = nil

        init(
            totalSeconds: Int,
            todaySeconds: Int,
            totalBooks: Int,
            totalDays: Int? = nil,
            currentStreak: Int? = nil,
            longestStreak: Int? = nil,
            weekSeconds: Int? = nil,
            prevWeekSeconds: Int? = nil,
            totalWordsRead: Int? = nil,
            firstRecordedDate: String? = nil,
            scope: ReadingSummaryScope? = nil,
            wordState: String? = nil,
            undatedDurationSeconds: Int? = nil,
            referenceDurationSeconds: Int? = nil
        ) {
            self.totalSeconds = totalSeconds
            self.todaySeconds = todaySeconds
            self.totalBooks = totalBooks
            self.totalDays = totalDays
            self.currentStreak = currentStreak
            self.longestStreak = longestStreak
            self.weekSeconds = weekSeconds
            self.prevWeekSeconds = prevWeekSeconds
            self.totalWordsRead = totalWordsRead
            self.firstRecordedDate = firstRecordedDate
            self.scope = scope
            self.wordState = wordState
            self.undatedDurationSeconds = undatedDurationSeconds
            self.referenceDurationSeconds = referenceDurationSeconds
        }

        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            totalSeconds = try c.decodeRoundedInt(forKey: .totalSeconds)
            todaySeconds = try c.decodeRoundedInt(forKey: .todaySeconds)
            totalBooks = try c.decodeRoundedInt(forKey: .totalBooks)
            totalDays = try c.decodeRoundedIntIfPresent(forKey: .totalDays)
            currentStreak = try c.decodeRoundedIntIfPresent(forKey: .currentStreak)
            longestStreak = try c.decodeRoundedIntIfPresent(forKey: .longestStreak)
            weekSeconds = try c.decodeRoundedIntIfPresent(forKey: .weekSeconds)
            prevWeekSeconds = try c.decodeRoundedIntIfPresent(forKey: .prevWeekSeconds)
            totalWordsRead = try c.decodeRoundedIntIfPresent(forKey: .totalWordsRead)
            firstRecordedDate = try c.decodeIfPresent(String.self, forKey: .firstRecordedDate)
            scope = try c.decodeIfPresent(ReadingSummaryScope.self, forKey: .scope)
            wordState = try c.decodeIfPresent(String.self, forKey: .wordState)
            undatedDurationSeconds = try c.decodeRoundedIntIfPresent(forKey: .undatedDurationSeconds)
            referenceDurationSeconds = try c.decodeRoundedIntIfPresent(forKey: .referenceDurationSeconds)
        }
    }
    struct ReadingDailyItem: Codable, Identifiable, Hashable {
        let date: String
        let durationSeconds: Int
        let totalWordsRead: Double?
        let progressDelta: Double?
        let finishedBookIds: [String]?
        var id: String { date }

        init(date: String, durationSeconds: Int, totalWordsRead: Double? = nil, progressDelta: Double? = nil, finishedBookIds: [String]? = nil) {
            self.date = date
            self.durationSeconds = durationSeconds
            self.totalWordsRead = totalWordsRead
            self.progressDelta = progressDelta
            self.finishedBookIds = finishedBookIds
        }

        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            date = try c.decode(String.self, forKey: .date)
            durationSeconds = try c.decodeRoundedInt(forKey: .durationSeconds)
            totalWordsRead = try c.decodeIfPresent(Double.self, forKey: .totalWordsRead)
            progressDelta = try c.decodeIfPresent(Double.self, forKey: .progressDelta)
            finishedBookIds = try c.decodeIfPresent([String].self, forKey: .finishedBookIds)
        }
    }
    struct ReadingHourlyItem: Codable, Identifiable, Hashable {
        let hour: Int
        let durationSeconds: Int
        let days: Int?
        var id: Int { hour }

        init(hour: Int, durationSeconds: Int, days: Int? = nil) {
            self.hour = hour
            self.durationSeconds = durationSeconds
            self.days = days
        }

        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            hour = try c.decodeRoundedInt(forKey: .hour)
            durationSeconds = try c.decodeRoundedInt(forKey: .durationSeconds)
            days = try c.decodeRoundedIntIfPresent(forKey: .days)
        }
    }
    struct ReadingBookStatItem: Codable, Identifiable, Hashable {
        let bookId: String
        let lastReadDate: String?
        let title: String
        let author: String?
        let coverKey: String?
        let coverPaletteId: String?
        let coverPaletteKey: String?
        let progress: Double?
        let durationSeconds: Int
        let days: Int?
        let readStatus: ReaderReadStatus?
        var id: String { bookId }

        init(
            bookId: String,
            title: String,
            author: String? = nil,
            coverKey: String? = nil,
            coverPaletteId: String? = nil,
            coverPaletteKey: String? = nil,
            progress: Double? = nil,
            durationSeconds: Int,
            days: Int? = nil,
            readStatus: ReaderReadStatus? = nil,
            lastReadDate: String? = nil
        ) {
            self.bookId = bookId
            self.lastReadDate = lastReadDate
            self.title = title
            self.author = author
            self.coverKey = coverKey
            self.coverPaletteId = coverPaletteId
            self.coverPaletteKey = coverPaletteKey
            self.progress = progress
            self.durationSeconds = durationSeconds
            self.days = days
            self.readStatus = readStatus
        }

        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            bookId = try c.decode(String.self, forKey: .bookId)
            lastReadDate = try c.decodeIfPresent(String.self, forKey: .lastReadDate)
            title = try c.decode(String.self, forKey: .title)
            author = try c.decodeIfPresent(String.self, forKey: .author)
            coverKey = try c.decodeIfPresent(String.self, forKey: .coverKey)
            coverPaletteId = try c.decodeIfPresent(String.self, forKey: .coverPaletteId)
            coverPaletteKey = try c.decodeIfPresent(String.self, forKey: .coverPaletteKey)
            progress = try c.decodeIfPresent(Double.self, forKey: .progress)
            durationSeconds = try c.decodeRoundedInt(forKey: .durationSeconds)
            days = try c.decodeRoundedIntIfPresent(forKey: .days)
            readStatus = try c.decodeIfPresent(ReaderReadStatus.self, forKey: .readStatus)
        }
    }
    struct ReadingCategoryStatItem: Codable, Identifiable, Hashable {
        let categoryPath: [String]?
        let name: String?
        let parentName: String?
        let durationSeconds: Int
        let bookCount: Int
        var id: String { categoryPath?.joined(separator: "/") ?? "__uncategorized__" }

        init(categoryPath: [String]?, name: String?, parentName: String?, durationSeconds: Int, bookCount: Int) {
            self.categoryPath = categoryPath
            self.name = name
            self.parentName = parentName
            self.durationSeconds = durationSeconds
            self.bookCount = bookCount
        }

        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            categoryPath = try c.decodeIfPresent([String].self, forKey: .categoryPath)
            name = try c.decodeIfPresent(String.self, forKey: .name)
            parentName = try c.decodeIfPresent(String.self, forKey: .parentName)
            durationSeconds = try c.decodeRoundedInt(forKey: .durationSeconds)
            bookCount = try c.decodeRoundedInt(forKey: .bookCount)
        }
    }
    struct ReadingTagStatItem: Codable, Identifiable, Hashable {
        let name: String
        let durationSeconds: Int
        let bookCount: Int?
        var id: String { name }

        init(name: String, durationSeconds: Int, bookCount: Int? = nil) {
            self.name = name
            self.durationSeconds = durationSeconds
            self.bookCount = bookCount
        }

        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            name = try c.decode(String.self, forKey: .name)
            durationSeconds = try c.decodeRoundedInt(forKey: .durationSeconds)
            bookCount = try c.decodeRoundedIntIfPresent(forKey: .bookCount)
        }
    }
    struct ReadingBookOverview: Decodable {
        struct Completion: Decodable, Identifiable, Hashable {
            let id: String
            let completedAt: Int
            let createdAt: Int
        }
        struct Ledger: Decodable {
            let sourceAvailable: Bool?
            let completions: [Completion]
            let readStatus: String?
            let contentWordCount: Int?
            let coverage: Double
            let coverageIntervals: [[Double]]?
            let totalSeconds: Int
            let readingDays: Int
            let totalWordsRead: Int?
            let wordState: String?
            let earliestDate: String?

            private enum CodingKeys: String, CodingKey {
                case sourceAvailable, completions, readStatus, contentWordCount, coverage, coverageIntervals, totalSeconds, readingDays, totalWordsRead, wordState, earliestDate
            }

            init(sourceAvailable: Bool?, completions: [Completion] = [], readStatus: String? = nil,
                 contentWordCount: Int? = nil, coverage: Double, coverageIntervals: [[Double]]?,
                 totalSeconds: Int, readingDays: Int, totalWordsRead: Int?, earliestDate: String?, wordState: String? = nil) {
                self.sourceAvailable = sourceAvailable
                self.completions = completions
                self.readStatus = readStatus
                self.contentWordCount = contentWordCount
                self.coverage = coverage
                self.coverageIntervals = coverageIntervals
                self.totalSeconds = totalSeconds
                self.readingDays = readingDays
                self.totalWordsRead = totalWordsRead
                self.wordState = wordState
                self.earliestDate = earliestDate
            }

            init(from decoder: Decoder) throws {
                let c = try decoder.container(keyedBy: CodingKeys.self)
                sourceAvailable = try c.decodeIfPresent(Bool.self, forKey: .sourceAvailable)
                completions = try c.decodeIfPresent([Completion].self, forKey: .completions) ?? []
                readStatus = try c.decodeIfPresent(String.self, forKey: .readStatus)
                contentWordCount = try c.decodeIfPresent(Int.self, forKey: .contentWordCount)
                coverage = try c.decode(Double.self, forKey: .coverage)
                coverageIntervals = try c.decodeIfPresent([[Double]].self, forKey: .coverageIntervals)
                totalSeconds = try c.decodeRoundedInt(forKey: .totalSeconds)
                readingDays = try c.decode(Int.self, forKey: .readingDays)
                totalWordsRead = try c.decodeIfPresent(Int.self, forKey: .totalWordsRead)
                wordState = try c.decodeIfPresent(String.self, forKey: .wordState)
                earliestDate = try c.decodeIfPresent(String.self, forKey: .earliestDate)
            }
        }
        struct Stats: Decodable {
            let totalSeconds: Int
            let readingDays: Int
            let daily: [ReadingDailyItem]
            let hourly: [ReadingHourlyItem]
            let remainingSeconds: Double?
            let wordsPerMinute: Double?
            let totalWordsRead: Int?
            let wordState: String?
            let referenceDurationSeconds: Int

            private enum CodingKeys: String, CodingKey {
                case totalSeconds, readingDays, daily, hourly, remainingSeconds, wordsPerMinute, totalWordsRead, wordState, referenceDurationSeconds
            }

            init(from decoder: Decoder) throws {
                let c = try decoder.container(keyedBy: CodingKeys.self)
                totalSeconds = try c.decodeRoundedInt(forKey: .totalSeconds)
                readingDays = try c.decode(Int.self, forKey: .readingDays)
                daily = try c.decode([ReadingDailyItem].self, forKey: .daily)
                hourly = try c.decodeIfPresent([ReadingHourlyItem].self, forKey: .hourly) ?? []
                remainingSeconds = try c.decodeIfPresent(Double.self, forKey: .remainingSeconds)
                wordsPerMinute = try c.decodeIfPresent(Double.self, forKey: .wordsPerMinute)
                totalWordsRead = try c.decodeIfPresent(Int.self, forKey: .totalWordsRead)
                wordState = try c.decodeIfPresent(String.self, forKey: .wordState)
                referenceDurationSeconds = try c.decodeRoundedIntIfPresent(forKey: .referenceDurationSeconds) ?? 0
            }
        }
        struct SessionsPage: Decodable {
            let items: [ReaderTime]
            let nextCursor: String?
        }
        let ledger: Ledger
        let stats: Stats
        let sessions: SessionsPage
    }
    struct ServerArchiveBook: Codable, Identifiable, Hashable {
        let bookVersionId: String
        let title: String?
        let author: String?
        let coverKey: String?
        let coverPaletteId: String?
        let coverPaletteKey: String?
        let imported: Bool?
        let format: String?
        let readStatus: ReaderReadStatus?
        let highlights: Int
        let bookmarks: Int
        let ideas: Int
        let reviews: Int
        let total: Int
        let durationSeconds: Int?
        let readingDays: Int?
        let progress: Double?
        let lastRecordAt: Int?
        let firstRecordAt: Int?
        let referenceDurationSeconds: Int?
        let coverUrl: URL?

        var id: String { bookVersionId }

        private enum CodingKeys: String, CodingKey {
            case bookVersionId, title, author, coverKey, coverPaletteId, coverPaletteKey, imported, format,
                 readStatus, highlights, bookmarks, ideas, reviews, total, durationSeconds, readingDays, progress, lastRecordAt, firstRecordAt, referenceDurationSeconds, coverUrl
        }

        init(bookVersionId: String, title: String?, author: String?, coverKey: String?, coverPaletteId: String?,
             coverPaletteKey: String?, imported: Bool?, format: String?, readStatus: ReaderReadStatus?,
             highlights: Int, bookmarks: Int, ideas: Int, reviews: Int, total: Int,
             durationSeconds: Int?, readingDays: Int?, progress: Double?, lastRecordAt: Int?,
             firstRecordAt: Int? = nil, referenceDurationSeconds: Int? = nil, coverUrl: URL? = nil) {
            self.bookVersionId = bookVersionId
            self.title = title
            self.author = author
            self.coverKey = coverKey
            self.coverPaletteId = coverPaletteId
            self.coverPaletteKey = coverPaletteKey
            self.imported = imported
            self.format = format
            self.readStatus = readStatus
            self.highlights = highlights
            self.bookmarks = bookmarks
            self.ideas = ideas
            self.reviews = reviews
            self.total = total
            self.durationSeconds = durationSeconds
            self.readingDays = readingDays
            self.progress = progress
            self.lastRecordAt = lastRecordAt
            self.firstRecordAt = firstRecordAt
            self.referenceDurationSeconds = referenceDurationSeconds
            self.coverUrl = coverUrl
        }

        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            bookVersionId = try c.decode(String.self, forKey: .bookVersionId)
            title = try c.decodeIfPresent(String.self, forKey: .title)
            author = try c.decodeIfPresent(String.self, forKey: .author)
            coverKey = try c.decodeIfPresent(String.self, forKey: .coverKey)
            coverPaletteId = try c.decodeIfPresent(String.self, forKey: .coverPaletteId)
            coverPaletteKey = try c.decodeIfPresent(String.self, forKey: .coverPaletteKey)
            imported = try c.decodeIfPresent(Bool.self, forKey: .imported)
            format = try c.decodeIfPresent(String.self, forKey: .format)
            readStatus = try c.decodeIfPresent(ReaderReadStatus.self, forKey: .readStatus)
            highlights = try c.decode(Int.self, forKey: .highlights)
            bookmarks = try c.decode(Int.self, forKey: .bookmarks)
            ideas = try c.decode(Int.self, forKey: .ideas)
            reviews = try c.decode(Int.self, forKey: .reviews)
            total = try c.decode(Int.self, forKey: .total)
            durationSeconds = try c.decodeRoundedIntIfPresent(forKey: .durationSeconds)
            readingDays = try c.decodeIfPresent(Int.self, forKey: .readingDays)
            progress = try c.decodeIfPresent(Double.self, forKey: .progress)
            lastRecordAt = try c.decodeIfPresent(Int.self, forKey: .lastRecordAt)
            firstRecordAt = try c.decodeIfPresent(Int.self, forKey: .firstRecordAt)
            referenceDurationSeconds = try c.decodeRoundedIntIfPresent(forKey: .referenceDurationSeconds)
            coverUrl = (try? c.decodeIfPresent(String.self, forKey: .coverUrl)).flatMap(URL.init(string:))
        }
    }
    struct ServerArchiveAnnotation: Decodable, Identifiable, Hashable {
        let id: String
        let type: ReaderMarkType
        let cfiRange: String?
        let cfiAnchor: String?
        let text: String?
        let note: String?
        let chapter: String?
        let style: String?
        let color: String?
        let revisionId: String?
        let locationAvailable: Bool?
        let createdAt: Int?
        let images: [ReaderContentImage]?
        let contextText: String?
        let chapterHref: String?
        let importChapterIndex: Int?
        let importLocator: String?
        let visibility: ReaderVisibility?
    }
    struct UploadResult: Decodable {
        struct Corresponding: Decodable { let id: String; let title: String }
        let data: ServerBook
        let duplicated: Bool
        let corresponding: Corresponding?
    }

    private struct Envelope<Value: Decodable>: Decodable { let data: Value }
    private struct Page: Decodable { let data: [ServerBook]; let total: Int; let pageSize: Int }
    private struct Login: Decodable { let user: Account }
    private struct LoginRequest: Encodable { let username: String; let password: String }
    private struct Health: Decodable { let ok: Bool; let readingSyncVersion: Int? }
    struct CatalogPage: Decodable {
        let items: [Work]
        let total: Int
        let pageSize: Int

        struct Work: Decodable {
            let id: String
            let title: String
            let author: String?
            let coverKey: String?
            let defaultVersionLinkId: String?
            let categoryPath: [String]?
            let tags: [String]?
            let pinnedAt: Int?
            let hidden: Bool?
            let effectiveHidden: Bool?
            let hiddenReason: String?
            let versions: [Version]

            var readableVersions: [Version] { versions.filter(\.isSupported) }

            func serverBook(for version: Version, libraryID: String, revisionID: String? = nil) -> ServerBook {
                let effective = version.effective
                return ServerBook(id: version.bookVersionId, title: effective?.title ?? title, format: version.format,
                                  revisionId: revisionID, size: version.size, author: effective?.author ?? author,
                                  coverKey: effective == nil ? coverKey : effective?.coverKey,
                                  coverPaletteKey: effective?.coverPaletteKey, categoryPath: categoryPath, tags: tags,
                                  sharedLibraryId: libraryID, sharedLibraryBookId: id, sharedVersionLinkId: version.id,
                                  collected: version.collected, ownsSource: version.ownsSource,
                                  sharedMetadata: version.metadata, sharedWordCount: version.wordCount,
                                  pinnedAt: pinnedAt, hidden: hidden,
                                  effectiveHidden: effectiveHidden == true || version.status == "unlisted",
                                  authors: effective?.authors)
            }
        }

        struct Version: Decodable, Identifiable {
            struct Effective: Decodable {
                let title: String
                let author: String?
                let authors: [String]?
                let description: String?
                let coverKey: String?
                let coverPaletteKey: String?
                let bookmeta: DeviceBookMetadata?
            }

            let id: String
            let bookVersionId: String
            let name: String?
            let status: String?
            let maintainable: Bool?
            let createdAt: Int?
            let meta: [String: ServiceJSON]?
            let format: String
            let size: Int?
            let collected: Bool?
            let ownsSource: Bool?
            let wordCount: Int?
            let effective: Effective?

            var isSupported: Bool { ["epub", "txt"].contains(format) }

            var metadata: DeviceBookMetadata {
                var metadata = effective?.bookmeta ?? DeviceBookMetadata()
                metadata.authors = effective?.authors
                metadata.description = effective?.description ?? metadata.description
                return metadata
            }
        }
    }

    enum RequestPriority: Int, Sendable {
        case foreground = 0
        case interactive = 1
        case background = 2
    }

    private actor RequestScheduler {
        private final class SharedWaiter: @unchecked Sendable {
            private let lock = NSLock()
            private var result: Result<(Data, URLResponse), Error>?
            private var continuation: CheckedContinuation<(Data, URLResponse), Error>?

            func attach(_ continuation: CheckedContinuation<(Data, URLResponse), Error>) {
                lock.lock()
                let result = self.result
                if result == nil { self.continuation = continuation }
                lock.unlock()
                if let result { continuation.resume(with: result) }
            }

            @discardableResult
            func finish(with result: Result<(Data, URLResponse), Error>) -> Bool {
                lock.lock()
                guard self.result == nil else {
                    lock.unlock()
                    return false
                }
                self.result = result
                let continuation = self.continuation
                self.continuation = nil
                lock.unlock()
                continuation?.resume(with: result)
                return true
            }
        }

        private struct SlotWaiter {
            let id: UUID
            var priority: RequestPriority
            let sequence: UInt64
            let continuation: CheckedContinuation<Void, Error>
        }

        private struct InflightRead {
            let id = UUID()
            let task: Task<(Data, URLResponse), Error>
            var waiters: Int
        }

        private let maxConcurrent = 6
        private let maxBackground = 2
        private var sequence: UInt64 = 0
        private var activeTotal = 0
        private var activeForeground = 0
        private var activeBackground = 0
        private var slotQueue: [SlotWaiter] = []
        private var inflightReads: [String: InflightRead] = [:]

        func cancelAll() {
            let pending = slotQueue
            slotQueue.removeAll()
            for waiter in pending {
                waiter.continuation.resume(throwing: CancellationError())
            }
            let inflight = inflightReads.values
            inflightReads.removeAll()
            for entry in inflight {
                entry.task.cancel()
            }
        }

        func data(for request: URLRequest, priority: RequestPriority, using session: URLSession) async throws -> (Data, URLResponse) {
            let isGet = (request.httpMethod ?? "GET").uppercased() == "GET"
            let dedupeKey = isGet ? request.url?.absoluteString : nil
            while true {
                try Task.checkCancellation()
                if let dedupeKey, var existing = inflightReads[dedupeKey] {
                    existing.waiters += 1
                    inflightReads[dedupeKey] = existing
                    return try await awaitShared(dedupeKey: dedupeKey, entryID: existing.id, task: existing.task)
                }
                if canStart(priority: priority) { break }
                try await waitForSlot(priority: priority)
            }

            activeTotal += 1
            if priority == .foreground { activeForeground += 1 }
            if priority == .background { activeBackground += 1 }

            let task = Task<(Data, URLResponse), Error> {
                try await session.data(for: request)
            }
            if let dedupeKey {
                let entry = InflightRead(task: task, waiters: 1)
                let entryID = entry.id
                inflightReads[dedupeKey] = entry
                Task {
                    _ = try? await task.value
                    self.completeTask(dedupeKey: dedupeKey, entryID: entryID, priority: priority)
                }
                return try await awaitShared(dedupeKey: dedupeKey, entryID: entryID, task: task)
            }
            defer {
                completeDirectTask(priority: priority)
            }
            return try await withTaskCancellationHandler {
                try await task.value
            } onCancel: {
                task.cancel()
            }
        }

        private func waitForSlot(priority: RequestPriority) async throws {
            let waiterID = UUID()
            sequence &+= 1
            let seq = sequence
            try await withTaskCancellationHandler {
                try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
                    if Task.isCancelled {
                        continuation.resume(throwing: CancellationError())
                        return
                    }
                    slotQueue.append(SlotWaiter(id: waiterID, priority: priority, sequence: seq, continuation: continuation))
                    drain()
                }
            } onCancel: {
                Task { await self.cancelSlotWaiter(id: waiterID) }
            }
        }

        private func cancelSlotWaiter(id: UUID) {
            if let idx = slotQueue.firstIndex(where: { $0.id == id }) {
                let waiter = slotQueue.remove(at: idx)
                waiter.continuation.resume(throwing: CancellationError())
            }
        }

        private func drain() {
            guard !slotQueue.isEmpty else { return }
            slotQueue.sort {
                if $0.priority.rawValue != $1.priority.rawValue {
                    return $0.priority.rawValue < $1.priority.rawValue
                }
                return $0.sequence < $1.sequence
            }
            var index = 0
            while index < slotQueue.count {
                if canStart(priority: slotQueue[index].priority) {
                    let waiter = slotQueue.remove(at: index)
                    waiter.continuation.resume()
                    return
                }
                index += 1
            }
        }

        private func completeTask(dedupeKey: String, entryID: UUID, priority: RequestPriority) {
            if inflightReads[dedupeKey]?.id == entryID {
                inflightReads[dedupeKey] = nil
            }
            completeDirectTask(priority: priority)
        }

        private func completeDirectTask(priority: RequestPriority) {
            activeTotal -= 1
            if priority == .foreground { activeForeground -= 1 }
            if priority == .background { activeBackground -= 1 }
            drain()
        }

        private func awaitShared(dedupeKey: String, entryID: UUID, task: Task<(Data, URLResponse), Error>) async throws -> (Data, URLResponse) {
            let waiter = SharedWaiter()
            return try await withTaskCancellationHandler {
                try await withCheckedThrowingContinuation { continuation in
                    waiter.attach(continuation)
                    Task {
                        do {
                            let value = try await task.value
                            waiter.finish(with: .success(value))
                        } catch {
                            waiter.finish(with: .failure(error))
                        }
                    }
                }
            } onCancel: {
                if waiter.finish(with: .failure(CancellationError())) {
                    Task { await self.releaseWaiter(for: dedupeKey, id: entryID) }
                }
            }
        }

        private func releaseWaiter(for dedupeKey: String, id: UUID) {
            guard var entry = inflightReads[dedupeKey], entry.id == id else { return }
            entry.waiters -= 1
            if entry.waiters <= 0 {
                inflightReads[dedupeKey] = nil
                entry.task.cancel()
            } else {
                inflightReads[dedupeKey] = entry
            }
        }

        private func canStart(priority: RequestPriority) -> Bool {
            if activeTotal >= maxConcurrent { return false }
            if priority == .background {
                if activeForeground > 0 || slotQueue.contains(where: { $0.priority == .foreground }) { return false }
                if activeBackground >= maxBackground { return false }
            }
            return true
        }
    }

    let baseURL: URL
    private let requestScheduler = RequestScheduler()
    private(set) var accountID: String?
    private(set) var accountInfo: Account?
    private var translationPreferenceWrite: Task<InstanceTranslationPreferences, Error>?
    private var fontPreferenceWrite: Task<Void, Error>?
    let session: URLSession
    private let redirectGuard: RedirectGuard
    private let cookies: HTTPCookieStorage?
    private var persistedToken: String?
    private var persistedTokenExpires: Date?
    private let aiConfigCache = SessionReadCache<InstanceAIConfiguration>(maxAge: .seconds(60))
    private let aiStatusCache = SessionReadCache<InstanceAIStatus>(maxAge: .seconds(30))
    private let aiThreadsCache = KeyedSessionCache<String, [InstanceAIThread]>(maxAge: .seconds(30), limit: 32)
    private let aiThreadDetailCache = KeyedSessionCache<String, InstanceAIThreadDetail>(maxAge: .seconds(30), limit: 32)
    private let aiProvidersCache = SessionReadCache<[InstanceReaderServiceProvider]>(maxAge: .seconds(300))
    private let speechServicesCache = SessionReadCache<[InstanceSpeechService]>(maxAge: .seconds(120))
    private let speechVoicesCache = KeyedSessionCache<String, [InstanceSpeechVoice]>(maxAge: .seconds(300), limit: 16)
    private let translationPrefsCache = SessionReadCache<InstanceTranslationPreferences>(maxAge: .seconds(120))
    let ideaComposerCache = KeyedSessionCache<String, IdeaComposer>(maxAge: .seconds(120), limit: 16)
    private let bookOverviewCache = KeyedSessionCache<String, ReadingBookOverview>(maxAge: .seconds(60), limit: 16)
    private var bookOverviewTimezone = TimeZone.current
    private let notificationsCache = KeyedSessionCache<Bool, InteractionPage<ReaderNotification>>(maxAge: .seconds(30), limit: 2)
    private let readerProfileCache = KeyedSessionCache<String, ReaderProfile>(maxAge: .seconds(60), limit: 16)
    private let personalActivityCache = KeyedSessionCache<String, ActivityPage>(maxAge: .seconds(45), limit: 16)
    private let libraryActivityCache = KeyedSessionCache<String, ActivityPage>(maxAge: .seconds(45), limit: 24)
    private let bookDetailCache = KeyedSessionCache<String, ServerBookDetail>(maxAge: .seconds(60), limit: 32)
    private let sharedWorkCache = KeyedSessionCache<String, CatalogPage.Work>(maxAge: .seconds(60), limit: 32)
    private let reviewContextCache = KeyedSessionCache<String, InstanceReviewContext>(maxAge: .seconds(60), limit: 32)
    private let metadataConfigCache = SessionReadCache<MetadataLookupConfiguration>(maxAge: .seconds(60))
    private let personalMetadataSourcesCache = SessionReadCache<[PersonalMetadataSource]>(maxAge: .seconds(30))
    private let personalMetadataSourceIconsCache = KeyedSessionCache<String, Data>(maxAge: .seconds(300), limit: 32)
    private let metadataSearchCache = KeyedSessionCache<String, [MetadataSearchCandidate]>(maxAge: .seconds(180), limit: 24)
    private let metadataDetailCache = KeyedSessionCache<String, MetadataSearchCandidate>(maxAge: .seconds(300), limit: 32)
    private var sharedOpeningGrants: [String: (revision: String, expiresAt: ContinuousClock.Instant)] = [:]
    private var readerEntryProgress: (key: String, cache: SessionReadCache<ReaderProgress?>)?
    private var warmedReaderOpening: (book: String, revision: String?, cache: SessionReadCache<ReaderOpening?>)?
    private var readerOpeningUnavailableUntil: ContinuousClock.Instant?
    private var catalogHomeUnavailableUntil: ContinuousClock.Instant?
    private let publicationEntries: NSCache<NSString, CachedPublicationEntry> = {
        let cache = NSCache<NSString, CachedPublicationEntry>()
        cache.totalCostLimit = 32 * 1024 * 1024
        cache.countLimit = 256
        return cache
    }()
    var account: ServerAccount? { accountID.map { ServerAccount(instance: baseURL, id: $0) } }

    init(address: String) throws {
        guard let url = URLComponents(string: address.trimmingCharacters(in: .whitespacesAndNewlines)),
              let host = url.host?.lowercased(), !host.isEmpty,
              url.user == nil, url.password == nil, url.query == nil, url.fragment == nil,
              url.scheme == "https" || url.scheme == "http",
              let base = url.url else { throw ServerError.address }
        baseURL = base
        let config = URLSessionConfiguration.ephemeral
        config.urlCache = nil
        config.timeoutIntervalForRequest = 30
        config.timeoutIntervalForResource = 180
        cookies = config.httpCookieStorage
        redirectGuard = RedirectGuard()
        session = URLSession(configuration: config, delegate: redirectGuard, delegateQueue: nil)
    }

    convenience init(saved: ServerSession) throws {
        try self.init(address: saved.account.instance.absoluteString)
        accountID = saved.account.id
        persistedToken = saved.token
        persistedTokenExpires = saved.expires
        guard let host = baseURL.host else { throw ServerError.address }
        var fields: [HTTPCookiePropertyKey: Any] = [
            .name: "bd_token", .value: saved.token, .domain: host, .path: "/"
        ]
        if let expires = saved.expires { fields[.expires] = expires }
        if baseURL.scheme == "https" { fields[.secure] = "TRUE" }
        if let cookie = HTTPCookie(properties: fields) { cookies?.setCookie(cookie) }
    }

    deinit { session.invalidateAndCancel() }

    private func saveSession(ifActive: Bool) throws {
        guard let account, let cookie = cookies?.cookies(for: baseURL)?.first(where: { $0.name == "bd_token" }) else { return }
        if ifActive, cookie.value == persistedToken, cookie.expiresDate == persistedTokenExpires { return }
        let previous = try ServerSession.load()
        if ifActive, previous?.account != account || previous?.token != persistedToken { return }
        let saved = ServerSession(account: account, token: cookie.value, expires: cookie.expiresDate)
        if previous?.account != account || previous?.token != saved.token || previous?.expires != saved.expires {
            try saved.save()
        }
        persistedToken = saved.token
        persistedTokenExpires = saved.expires
    }

    func login(username: String, password: String) async throws {
        let health: Health = try await get(["health"])
        guard health.ok else { throw ServerError.invalidResponse }
        var request = try request(["auth", "login"])
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONEncoder().encode(LoginRequest(username: username, password: password))
        let result: Login = try await decode(Envelope<Login>.self, request).data
        let account: Account = try await get(["auth", "me"])
        guard account.id == result.user.id else { throw ServerError.invalidResponse }
        accountID = account.id
        accountInfo = account
        try saveSession(ifActive: false)
    }

    func logout() async throws {
        publicationEntries.removeAllObjects()
        discardRuleCatalogs()
        accountID = nil
        accountInfo = nil
        clearSessionReads()
        defer { session.invalidateAndCancel() }
        var request = try request(["auth", "logout"])
        request.httpMethod = "POST"
        let (_, response) = try await session.data(for: request)
        try check(response)
    }

    func currentAccount() async throws -> Account {
        let me: Account = try await get(["auth", "me"])
        try acceptAccount(me)
        return me
    }

    func acceptAccount(_ result: Account) throws {
        guard result.id == accountID else { throw ServerError.status(403) }
        accountInfo = result
    }

    func changePassword(old: String, new: String) async throws {
        guard let account else { throw ServerError.status(401) }
        let token = persistedToken
        let _: ServiceJSON = try await interactionWrite("POST", ["auth", "password"], ["oldPassword": old, "newPassword": new])
        publicationEntries.removeAllObjects()
        discardRuleCatalogs()
        accountID = nil
        accountInfo = nil
        clearSessionReads()
        session.invalidateAndCancel()
        if let saved = try ServerSession.load(), saved.account == account, saved.token == token {
            try ServerSession.clear()
        }
    }

    func instanceInfo() async throws -> Instance { try await get(["auth", "instance"]) }
    func versionInfo() async throws -> Information { try await get(["system", "info"]) }
    func preferences() async throws -> Preferences { try await get(["settings"]) }

    func saveSpeechPreferences(_ config: InstanceSpeechConfiguration, follow: Bool) async throws -> Preferences {
        try await readingMutation("PUT", ["settings"], [
            "ttsEngine": config.engine.rawValue, "ttsServiceId": config.serviceID as Any? ?? NSNull(),
            "ttsVoiceId": config.voiceID ?? "", "ttsRate": config.rate, "ttsAutoNext": config.autoNext, "ttsFollow": follow
        ])
    }

    func setNormalizeTitle(_ enabled: Bool) async throws -> Preferences {
        try await readingMutation("PUT", ["settings"], ["library": ["normalizeTitle": enabled]])
    }

    func setTrashAutoCleanDays(_ days: Int) async throws -> Preferences {
        try await readingMutation("PUT", ["settings"], ["trash": ["autoCleanDays": days]])
    }

    func updateProfilePreferences(
        isPublic: Bool? = nil,
        showPublicStats: Bool? = nil,
        showPublicShowcase: Bool? = nil,
        showPublicActivity: Bool? = nil
    ) async throws -> Preferences {
        var patch: [String: Any] = [:]
        if let isPublic { patch["isPublic"] = isPublic }
        if let showPublicStats { patch["showPublicStats"] = showPublicStats }
        if let showPublicShowcase { patch["showPublicShowcase"] = showPublicShowcase }
        if let showPublicActivity { patch["showPublicActivity"] = showPublicActivity }
        guard !patch.isEmpty else { throw ReaderServiceError.invalidInput }
        let result: Preferences = try await readingMutation("PUT", ["settings"], ["profile": patch])
        await MainActor.run { self.invalidateProfileCaches() }
        return result
    }

    func readingSummary(today: String, from: String? = nil, to: String? = nil) async throws -> ReadingSummary {
        var query = [URLQueryItem(name: "today", value: today), URLQueryItem(name: "timezone", value: TimeZone.current.identifier)]
        if let from { query.append(URLQueryItem(name: "from", value: from)) }
        if let to { query.append(URLQueryItem(name: "to", value: to)) }
        return try await get(["reading-records", "summary"], query: query)
    }

    func readingDaily(from: String? = nil, to: String? = nil, includeMetrics: Bool = false) async throws -> [ReadingDailyItem] {
        var query: [URLQueryItem] = []
        if let from { query.append(URLQueryItem(name: "from", value: from)) }
        if let to { query.append(URLQueryItem(name: "to", value: to)) }
        if includeMetrics {
            query.append(URLQueryItem(name: "includeMetrics", value: "1"))
            query.append(URLQueryItem(name: "timezone", value: TimeZone.current.identifier))
        }
        return try await get(["reading-records", "daily"], query: query)
    }

    func readingHourly(from: String? = nil, to: String? = nil, timezone: String = TimeZone.current.identifier) async throws -> [ReadingHourlyItem] {
        var query = [URLQueryItem(name: "timezone", value: timezone)]
        if let from { query.append(URLQueryItem(name: "from", value: from)) }
        if let to { query.append(URLQueryItem(name: "to", value: to)) }
        return try await get(["reading-records", "hourly"], query: query)
    }

    func readingByBook(from: String? = nil, to: String? = nil) async throws -> [ReadingBookStatItem] {
        var query = [URLQueryItem(name: "includeMetrics", value: "1")]
        if let from { query.append(URLQueryItem(name: "from", value: from)) }
        if let to { query.append(URLQueryItem(name: "to", value: to)) }
        return try await get(["reading-records", "by-book"], query: query)
    }

    func readingByCategory(from: String? = nil, to: String? = nil) async throws -> [ReadingCategoryStatItem] {
        var query: [URLQueryItem] = []
        if let from { query.append(URLQueryItem(name: "from", value: from)) }
        if let to { query.append(URLQueryItem(name: "to", value: to)) }
        return try await get(["reading-records", "by-category"], query: query)
    }

    func readingByTag(from: String? = nil, to: String? = nil) async throws -> [ReadingTagStatItem] {
        var query: [URLQueryItem] = []
        if let from { query.append(URLQueryItem(name: "from", value: from)) }
        if let to { query.append(URLQueryItem(name: "to", value: to)) }
        return try await get(["reading-records", "by-tag"], query: query)
    }

    @MainActor
    func cachedReadingBookOverview(bookID: String) -> ReadingBookOverview? {
        guard account != nil, bookOverviewTimezone == .current else { return nil }
        return bookOverviewCache.cachedValue(for: bookID)
    }

    @MainActor
    func invalidateReadingBookOverview(for content: ReadingContent) {
        guard let scope = try? readingScope(content) else { return }
        bookOverviewCache.invalidate(for: scope.book, discard: true)
    }

    @MainActor
    func readingBookOverview(bookID: String, limit: Int = 50, scope: ArchiveDateScope = .init(), force: Bool = false) async throws -> ReadingBookOverview {
        let route = ["reading-records", "book", bookID, "overview"]
        let query = scope.queryItems + [URLQueryItem(name: "limit", value: String(limit))]
        guard limit == 50, !scope.isBounded, scope.timezone == .current else {
            return try await get(route, query: query)
        }
        if bookOverviewTimezone != scope.timezone {
            bookOverviewCache.invalidateAll(discard: true)
            bookOverviewTimezone = scope.timezone
        }
        return try await keyedSessionRead(bookOverviewCache, key: bookID, force: force) {
            try await self.get(route, query: query)
        }
    }

    func readingCompletionLedger(for content: ReadingContent) async throws -> ReadingBookOverview.Ledger {
        let scope = try readingScope(content)
        let overview = try await readingBookOverview(bookID: scope.book, limit: 1)
        _ = try readingScope(content)
        return overview.ledger
    }

    func books(filter: BookQueryFilter = BookQueryFilter(), trash: Bool = false, limit: Int? = nil) async throws -> [ServerBook] {
        var result: [ServerBook] = []
        var page = 1
        while true {
            var query = pagination(page)
            query.append(URLQueryItem(name: "sortBy", value: filter.sortBy.rawValue))
            query.append(URLQueryItem(name: "sortOrder", value: filter.sortOrder.rawValue))
            if trash { query.append(URLQueryItem(name: "trash", value: "1")) }
            let trimmed = filter.search.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty { query.append(URLQueryItem(name: "search", value: trimmed)) }
            if let shelfId = filter.shelfId { query.append(URLQueryItem(name: "shelfId", value: shelfId)) }
            if filter.categoryPath == [] {
                query.append(URLQueryItem(name: "category", value: "none"))
            } else if let categoryPath = filter.categoryPath,
               let data = try? JSONEncoder().encode(categoryPath),
               let encoded = String(data: data, encoding: .utf8) {
                query.append(URLQueryItem(name: "category", value: encoded))
            }
            if let tag = filter.tag { query.append(URLQueryItem(name: "tag", value: tag)) }
            if let format = filter.format { query.append(URLQueryItem(name: "format", value: format)) }
            if let readStatus = filter.readStatus { query.append(URLQueryItem(name: "readStatus", value: readStatus.rawValue)) }
            if let author = filter.author { query.append(URLQueryItem(name: "author", value: author)) }
            if let series = filter.series { query.append(URLQueryItem(name: "series", value: series)) }
            if filter.showHidden { query.append(URLQueryItem(name: "showHidden", value: "1")) }
            let response = try await decode(Page.self, request(["books"], query: query))
            result.append(contentsOf: response.data.filter(\.readable))
            if let limit, result.count >= limit { return Array(result.prefix(limit)) }
            if response.data.isEmpty || page * response.pageSize >= response.total { return result }
            page += 1
        }
    }

    @discardableResult
    func moveToTrash(_ id: String) async throws -> CatalogUndo? {
        let receipt = try await trashBooks(ids: [id])
        guard receipt.data.succeeded == 1 else { throw ServerError.api(409, code: "BOOK_NOT_FOUND", message: "This book could not be moved to the trash.") }
        return receipt.undo
    }

    func restoreBook(_ id: String) async throws { try await bookLifecycle("POST", ["books", id, "restore"]) }
    func permanentlyDeleteBook(_ id: String, deletedAt: Int) async throws {
        guard try await books(trash: true).contains(where: { $0.id == id && $0.deletedAt == deletedAt }) else {
            throw ServerError.status(409)
        }
        try await purgeBook(id, expectedDeletedAt: deletedAt)
    }

    func purgeBook(_ id: String, expectedDeletedAt deletedAt: Int) async throws {
        try await bookLifecycle("DELETE", ["books", id, "permanent"], query: [URLQueryItem(name: "expectedDeletedAt", value: String(deletedAt))])
    }

    func bookLifecycle(_ method: String, _ path: [String], query: [URLQueryItem] = []) async throws {
        var request = try request(path, query: query)
        request.httpMethod = method
        let (data, response) = try await requestScheduler.data(for: request, priority: .foreground, using: session)
        try check(response, data: data)
    }

    func upload(_ file: URL, allowCorresponding: Bool = false) async throws -> UploadResult {
        guard accountID != nil else { throw ServerError.status(401) }
        let account = try await currentAccount()
        let instance = try await instanceInfo()
        guard account.role == "owner" || instance.allowUserUpload != false else { throw ServerError.status(403) }
        let maxBytes = min(ReadingPublication.maxFileSize, instance.uploadMaxBytes ?? ReadingPublication.maxFileSize)
        let boundary = UUID().uuidString
        let payload = try await Task.detached(priority: .userInitiated) {
            try Self.uploadPayload(file, boundary: boundary, allowCorresponding: allowCorresponding, maxBytes: maxBytes)
        }.value
        defer { try? FileManager.default.removeItem(at: payload) }
        var request = try request(["books"])
        request.httpMethod = "POST"
        request.setValue("multipart/form-data; boundary=\(boundary)", forHTTPHeaderField: "Content-Type")
        let (data, response) = try await session.upload(for: request, fromFile: payload)
        try check(response, data: data)
        return try JSONDecoder().decode(UploadResult.self, from: data)
    }

    nonisolated static func uploadPayload(_ file: URL, boundary: String, allowCorresponding: Bool, maxBytes: Int) throws -> URL {
        let accessing = file.startAccessingSecurityScopedResource()
        defer { if accessing { file.stopAccessingSecurityScopedResource() } }
        let format = file.pathExtension.lowercased()
        guard ["epub", "txt"].contains(format) else { throw PublicationError.unsupported }
        let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
        guard size > 0, size <= maxBytes else { throw PublicationError.size }
        let filename = file.lastPathComponent.map { character in
            character == "\"" || character == "\\" || character.isNewline ? "_" : String(character)
        }.joined()
        let mime = format == "epub" ? "application/epub+zip" : "text/plain"
        let payload = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try Data().write(to: payload, options: .withoutOverwriting)
        do {
            let output = try FileHandle(forWritingTo: payload)
            defer { try? output.close() }
            let input = try FileHandle(forReadingFrom: file)
            defer { try? input.close() }
            if allowCorresponding {
                try output.write(contentsOf: Data("--\(boundary)\r\nContent-Disposition: form-data; name=\"allowCorresponding\"\r\n\r\ntrue\r\n".utf8))
            }
            try output.write(contentsOf: Data("--\(boundary)\r\nContent-Disposition: form-data; name=\"file\"; filename=\"\(filename)\"\r\nContent-Type: \(mime)\r\n\r\n".utf8))
            var copied = 0
            while let chunk = try input.read(upToCount: 512 * 1024), !chunk.isEmpty {
                copied += chunk.count
                guard copied <= size else { throw PublicationError.size }
                try output.write(contentsOf: chunk)
            }
            guard copied == size else { throw PublicationError.size }
            try output.write(contentsOf: Data("\r\n--\(boundary)--\r\n".utf8))
            return payload
        } catch {
            try? FileManager.default.removeItem(at: payload)
            throw error
        }
    }

    func allLibraries() async throws -> (privateLibrary: ServerLibrary?, shared: [ServerLibrary]) {
        let libraries: [ServerLibrary] = try await get(["libraries"])
        return (libraries.first { $0.type == "private" }, libraries.filter { $0.type == "shared" })
    }

    func libraries() async throws -> [ServerLibrary] {
        try await allLibraries().shared
    }

    func renamePrivateLibrary(_ libraryID: String, name: String) async throws -> ServerLibrary {
        try await readingMutation("PATCH", ["libraries", libraryID], ["name": name])
    }

    func joinLibrary(_ libraryID: String, accessPassword: String? = nil) async throws -> LibraryJoinReceipt {
        var body: [String: Any] = [:]
        if let accessPassword, !accessPassword.isEmpty {
            body["accessPassword"] = accessPassword
        }
        return try await readingMutation("POST", ["libraries", libraryID, "join"], body)
    }

    func previewLibraryInvite(token: String) async throws -> LibraryInvitePreview {
        try await readingMutation("POST", ["libraries", "invites", "preview"], ["token": token])
    }

    func joinLibraryByInvite(token: String) async throws -> LibraryInviteJoinReceipt {
        try await readingMutation("POST", ["libraries", "invites", "join"], ["token": token])
    }

    func shelves(showHidden: Bool = false) async throws -> [ServerShelf] {
        try await get(["shelves"], query: showHidden ? [URLQueryItem(name: "showHidden", value: "1")] : [])
    }

    func createShelf(name: String) async throws -> ServerShelf {
        try await readingMutation("POST", ["shelves"], ["name": name])
    }

    func renameShelf(_ shelfID: String, name: String) async throws -> ServerShelf {
        try await readingMutation("PUT", ["shelves", shelfID], ["name": name])
    }

    func deleteShelf(_ shelfID: String) async throws {
        var request = try request(["shelves", shelfID])
        request.httpMethod = "DELETE"
        let (data, response) = try await requestScheduler.data(for: request, priority: .foreground, using: session)
        try check(response, data: data)
    }

    func categories(in libraryID: String, showHidden: Bool = false) async throws -> [ServerCategory] {
        try await get(["libraries", libraryID, "categories"], query: showHidden ? [URLQueryItem(name: "showHidden", value: "1")] : [])
    }

    func tags(in libraryID: String? = nil, showHidden: Bool = false) async throws -> [ServerTag] {
        let path = libraryID.map { ["libraries", $0, "tags"] } ?? ["tags"]
        return try await get(path, query: showHidden ? [URLQueryItem(name: "showHidden", value: "1")] : [])
    }

    func privateCatalogCategories(in libraryID: String) async throws -> (all: [ServerCategory], visible: [ServerCategory]) {
        async let all = categories(in: libraryID, showHidden: true)
        async let visible = categories(in: libraryID)
        return try await (all, visible)
    }

    func privateCatalogTags() async throws -> (all: [ServerTag], visible: [ServerTag]) {
        async let all = tags(showHidden: true)
        async let visible = tags()
        return try await (all, visible)
    }

    func books(in library: ServerLibrary, filter: BookQueryFilter = BookQueryFilter()) async throws -> [ServerBook] {
        var result: [ServerBook] = []
        var page = 1
        while true {
            var query = pagination(page)
            query.append(URLQueryItem(name: "sortBy", value: filter.sortBy.rawValue))
            query.append(URLQueryItem(name: "sortOrder", value: filter.sortOrder.rawValue))
            let trimmed = filter.search.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty { query.append(URLQueryItem(name: "q", value: trimmed)) }
            if filter.categoryPath == [] {
                query.append(URLQueryItem(name: "category", value: "none"))
            } else if let categoryPath = filter.categoryPath,
               let data = try? JSONEncoder().encode(categoryPath),
               let encoded = String(data: data, encoding: .utf8) {
                query.append(URLQueryItem(name: "category", value: encoded))
            }
            if filter.categoryPath?.isEmpty == false {
                query.append(URLQueryItem(name: "categoryScope", value: filter.categoryDirectOnly ? "direct" : "subtree"))
            }
            if let tag = filter.tag { query.append(URLQueryItem(name: "tag", value: tag)) }
            if let format = filter.format { query.append(URLQueryItem(name: "format", value: format)) }
            if let author = filter.author { query.append(URLQueryItem(name: "author", value: author)) }
            if let series = filter.series { query.append(URLQueryItem(name: "series", value: series)) }
            let response: CatalogPage = try await get(["libraries", library.id, "books"], query: query)
            for work in response.items {
                let versions = work.readableVersions
                if let version = versions.first(where: { $0.id == work.defaultVersionLinkId }) ?? versions.first {
                    result.append(work.serverBook(for: version, libraryID: library.id))
                }
            }
            if response.items.isEmpty || page * response.pageSize >= response.total { return result }
            page += 1
        }
    }

    func sharedWork(libraryID: String, workID: String) async throws -> CatalogPage.Work {
        try await get(["libraries", libraryID, "books", workID])
    }

    func coverData(for bookID: String, archive: Bool = false) async -> Data? {
        guard accountID != nil else { return nil }
        let route = archive ? ["archive", "books", bookID, "cover"] : ["books", bookID, "cover"]
        let query = archive ? [] : [URLQueryItem(name: "size", value: "thumb")]
        guard let request = try? request(route, query: query),
              let (data, response) = try? await requestScheduler.data(for: request, priority: .background, using: session),
              let http = response as? HTTPURLResponse,
              (200..<300).contains(http.statusCode),
              !data.isEmpty else {
            return nil
        }
        return data
    }

    func detail(for bookID: String) async throws -> ServerBook {
        try await get(["books", bookID])
    }

    func bookDetail(for bookID: String) async throws -> ServerBookDetail {
        let req = try request(["books", bookID])
        let (data, response) = try await session.data(for: req)
        try check(response, data: data)

        struct BookMetaPayload: Decodable {
            let bookmeta: DeviceBookMetadata?
            let wordCount: Int?
        }
        struct SourceMarker: Decodable {}
        struct DetailPayload: Decodable {
            let kind: String?
            let authors: [String]?
            let meta: BookMetaPayload?
            let source: SourceMarker?
            let descriptionOverride: String?
            let descriptionOverridden: Bool?
        }

        let book = try JSONDecoder().decode(Envelope<ServerBook>.self, from: data).data
        let extra = try JSONDecoder().decode(Envelope<DetailPayload>.self, from: data).data

        var rawBookmeta: [String: Any] = [:]
        if let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
           let dataObj = root["data"] as? [String: Any],
           let metaObj = dataObj["meta"] as? [String: Any],
           let bmObj = metaObj["bookmeta"] as? [String: Any] {
            rawBookmeta = bmObj
        }

        let fallbackAuthors: [String] = {
            if let list = extra.authors, !list.isEmpty { return list }
            let trimmed = book.author?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            return trimmed.isEmpty ? [] : [trimmed]
        }()

        var metadata = extra.meta?.bookmeta ?? DeviceBookMetadata()
        if metadata.title == nil { metadata.title = book.title }
        if metadata.authors == nil, !fallbackAuthors.isEmpty { metadata.authors = fallbackAuthors }

        return ServerBookDetail(
            book: book,
            authors: fallbackAuthors,
            metadata: metadata,
            rawBookmeta: rawBookmeta,
            wordCount: extra.meta?.wordCount,
            isCollectedShared: extra.kind.map { $0 == "shared" } ?? (extra.source != nil),
            descriptionOverride: extra.descriptionOverride,
            descriptionOverridden: extra.descriptionOverridden ?? (extra.descriptionOverride != nil)
        )
    }

    func savePrivateBook(_ bookID: String, book: [String: Any]? = nil, organization: [String: Any]? = nil,
                         cover: BookCoverChange = .unchanged) async throws -> ServerBook {
        try await savePrivateBookReceipt(bookID, book: book, organization: organization, cover: cover).data
    }

    func savePrivateBookReceipt(_ bookID: String, book: [String: Any]? = nil, organization: [String: Any]? = nil,
                                cover: BookCoverChange = .unchanged) async throws -> CatalogReceipt<ServerBook> {
        var payload: [String: Any] = [:]
        if let book { payload["book"] = book }
        if let organization { payload["organization"] = organization }
        switch cover {
        case .unchanged: break
        case .remove: payload["cover"] = "remove"
        case .set(let file):
            return try await saveBookWithCoverReceipt(bookID, fields: payload, cover: file)
        }
        return try await catalogMutation("POST", ["books", bookID, "save"], payload)
    }

    func updateReadStatus(_ status: ReaderReadStatus, for bookID: String) async throws -> ServerBook {
        try await readingMutation("PATCH", ["books", bookID], ["readStatus": status.rawValue])
    }

    func collectVersion(libraryID: String, versionLinkID: String) async throws -> Bool {
        struct CollectResult: Decodable {
            let alreadyExists: Bool?
        }
        let result: CollectResult = try await readingMutation("POST", ["libraries", libraryID, "versions", versionLinkID, "collect"], [:])
        return result.alreadyExists ?? false
    }

    func readingContent(for book: ServerBook, accountID: String) throws -> ReadingContent {
        guard self.accountID == accountID else { throw ServerError.status(403) }
        guard book.readable else { throw PublicationError.unsupported }
        guard let revision = book.revisionId, !revision.isEmpty else { throw PublicationError.revision }
        return .server(instance: baseURL, accountID: accountID, bookVersionID: book.id, revisionID: revision)
    }

    func onlinePublication(for book: ServerBook, content: ReadingContent) async throws -> ReadingPublication {
        let scope = try readingScope(content)
        let request = try request(["books", scope.book, "reader", "manifest"], query: [
            URLQueryItem(name: "revisionId", value: scope.revision)
        ])
        let (data, response) = try await requestScheduler.data(for: request, priority: .foreground, using: session)
        try Task.checkCancellation()
        do {
            try check(response, data: data)
        } catch let error as ServerError where (error.httpStatus == 404 && error.code == nil)
            || (error.httpStatus == 415 && error.code == "READER_ENTRY_UNSUPPORTED") {
            return try await downloadPublication(for: book, content: content)
        }
        let manifest = try JSONDecoder().decode(Envelope<ServerPublicationManifest.Metadata>.self, from: data).data
        guard manifest.bookId == scope.book, manifest.revisionId == scope.revision else { throw PublicationError.revision }
        if manifest.formatVersion != 1 {
            return try await downloadPublication(for: book, content: content)
        }
        return ReadingPublication(title: book.title, author: book.displayAuthor, content: content, readStatus: book.readStatus, format: book.format, coverKey: book.coverKey,
                                  manifest: ServerPublicationManifest(data: data, entries: manifest.entries, size: manifest.size),
                                  ideaLibraryID: book.ideaLibraryID, ideaListingID: book.ideaListingID)
    }

    func cachedPublicationManifest(_ data: Data, content: ReadingContent) -> ServerPublicationManifest? {
        guard let scope = try? readingScope(content),
              let metadata = try? JSONDecoder().decode(Envelope<ServerPublicationManifest.Metadata>.self, from: data).data,
              metadata.bookId == scope.book, metadata.revisionId == scope.revision, metadata.formatVersion == 1 else { return nil }
        return ServerPublicationManifest(data: data, entries: metadata.entries, size: metadata.size)
    }

    struct ReaderOpening: Sendable {
        let book: ServerBook
        let progress: ReaderProgress?
        let manifest: ServerPublicationManifest?
        let firstEntry: (path: String, data: Data)?
        let useFile: Bool
    }

    func prefetchReaderOpening(for book: ServerBook, cachedRevision: String?) async {
        let warmed = SessionReadCache<ReaderOpening?>(maxAge: .seconds(45))
        warmedReaderOpening?.cache.invalidate(discard: true)
        warmedReaderOpening = (book.id, cachedRevision, warmed)
        do {
            if let opening = try await sessionRead(warmed, force: false, fetch: {
                try await self.fetchReaderOpening(book.id, cachedRevision: cachedRevision, metadataOnly: false, priority: .background)
            }) {
                if let rev = opening.book.revisionId {
                    recordSharedOpeningGrant(bookID: opening.book.id, revision: rev)
                }
            } else {
                await prefetchReaderProgress(for: book)
            }
        } catch {}
    }

    func readerOpening(_ bookID: String, cachedRevision: String? = nil, metadataOnly: Bool = false) async throws -> ReaderOpening? {
        if !metadataOnly, let warmed = warmedReaderOpening, warmed.book == bookID, warmed.revision == cachedRevision {
            warmedReaderOpening = nil
            return try await sessionRead(warmed.cache, force: false) {
                try await self.fetchReaderOpening(bookID, cachedRevision: cachedRevision, metadataOnly: false, priority: .foreground)
            }
        }
        return try await fetchReaderOpening(bookID, cachedRevision: cachedRevision, metadataOnly: metadataOnly, priority: .foreground)
    }

    private func fetchReaderOpening(_ bookID: String, cachedRevision: String?, metadataOnly: Bool, priority: RequestPriority = .foreground) async throws -> ReaderOpening? {
        guard let account else { throw ServerError.status(401) }
        if let until = readerOpeningUnavailableUntil, until > .now { return nil }
        struct Payload: Decodable {
            struct Publication: Decodable {
                let mode: String
                let manifest: ServerPublicationManifest.Metadata?
            }
            let book: ServerBook
            let progress: ReaderProgress?
            let publication: Publication
        }
        let query = [
            URLQueryItem(name: "expectedUserId", value: account.id),
            cachedRevision.map { URLQueryItem(name: "cachedRevisionId", value: $0) },
            metadataOnly ? URLQueryItem(name: "metadataOnly", value: "1") : nil,
        ].compactMap { $0 }
        let (data, response) = try await requestScheduler.data(for: request(["books", bookID, "reader", "open"], query: query), priority: priority, using: session)
        try Task.checkCancellation()
        guard self.account == account else { throw CancellationError() }
        do {
            try check(response, data: data)
        } catch let error as ServerError where error.httpStatus == 404 && error.code == nil {
            readerOpeningUnavailableUntil = .now.advanced(by: .seconds(60))
            return nil
        }
        readerOpeningUnavailableUntil = nil
        let payload = try JSONDecoder().decode(Envelope<Payload>.self, from: data).data
        guard payload.book.id == bookID else { throw PublicationError.revision }
        let publication = payload.publication
        var manifest: ServerPublicationManifest?
        var firstEntry: (path: String, data: Data)?
        var useFile = publication.mode == "file"
        switch publication.mode {
        case "manifest":
            guard let metadata = publication.manifest, metadata.bookId == bookID,
                  metadata.revisionId == payload.book.revisionId else { throw PublicationError.revision }
            if metadata.formatVersion != 1 {
                useFile = true
                break
            }
            guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let body = root["data"] as? [String: Any],
                  let delivery = body["publication"] as? [String: Any],
                  let contents = delivery["manifest"] else { throw ServerError.invalidResponse }
            let manifestData = try JSONSerialization.data(withJSONObject: ["data": contents])
            manifest = ServerPublicationManifest(data: manifestData, entries: metadata.entries, size: metadata.size)
            if let initial = delivery["initialEntry"] as? [String: Any], let path = initial["path"] as? String,
               let markup = initial["data"], metadata.entries.contains(where: { $0.path == path }) {
                firstEntry = (path, try JSONSerialization.data(withJSONObject: ["data": markup]))
            }
        case "cached":
            guard cachedRevision != nil, cachedRevision == payload.book.revisionId else { throw PublicationError.revision }
        case "metadata":
            guard metadataOnly else { throw ServerError.invalidResponse }
        case "file": break
        default: throw ServerError.invalidResponse
        }
        return ReaderOpening(book: payload.book, progress: payload.progress, manifest: manifest, firstEntry: firstEntry, useFile: useFile)
    }

    func seedPublicationEntry(_ entry: (path: String, data: Data), content: ReadingContent) {
        let key = "\(content.positionKey):\(entry.path)" as NSString
        publicationEntries.setObject(CachedPublicationEntry(data: entry.data, mime: "application/json"), forKey: key,
                                     cost: entry.data.count)
    }

    func discardPublicationEntries() {
        publicationEntries.removeAllObjects()
    }

    func publicationRange(content: ReadingContent, offset: Int, length: Int, size: Int) async throws -> Data {
        let scope = try readingScope(content)
        var request = try request(["books", scope.book, "file"], query: [
            URLQueryItem(name: "reader", value: "1"), URLQueryItem(name: "revisionId", value: scope.revision)
        ])
        let end = offset + length - 1
        request.setValue("bytes=\(offset)-\(end)", forHTTPHeaderField: "Range")
        let (bytes, response) = try await session.bytes(for: request)
        defer { bytes.task.cancel() }
        try check(response)
        if (response as? HTTPURLResponse)?.statusCode == 200 { throw ServerError.status(501) }
        guard let http = response as? HTTPURLResponse, http.statusCode == 206,
              http.value(forHTTPHeaderField: "Content-Range") == "bytes \(offset)-\(end)/\(size)" else {
            throw ServerError.invalidResponse
        }
        var data = Data()
        data.reserveCapacity(length)
        for try await byte in bytes {
            guard data.count < length else { throw ServerError.invalidResponse }
            data.append(byte)
        }
        try Task.checkCancellation()
        _ = try readingScope(content)
        guard data.count == length else { throw ServerError.invalidResponse }
        return data
    }

    func searchPublication(content: ReadingContent, parameters: [String: Any],
                           receive: (String) async throws -> Void) async throws -> Bool {
        let scope = try readingScope(content)
        var parameters = parameters
        parameters["revisionId"] = scope.revision
        var request = try request(["books", scope.book, "reader", "search"])
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: parameters)
        let (bytes, response) = try await session.bytes(for: request)
        defer { bytes.task.cancel() }
        if let http = response as? HTTPURLResponse, http.statusCode == 404,
           http.mimeType != "application/json" { return false }
        try check(response)
        for try await line in bytes.lines {
            try Task.checkCancellation()
            let event = try JSONDecoder().decode(PublicationSearchEvent.self, from: Data(line.utf8))
            guard event.revisionId == scope.revision else { throw PublicationError.revision }
            try await receive(line)
            if event.type == "terminal" { break }
        }
        _ = try readingScope(content)
        return true
    }

    private struct PublicationSearchEvent: Decodable {
        let type: String
        let revisionId: String
    }

    struct PublicationReplacementCountResult: Sendable {
        let counts: [String: Int]
        let complete: Bool
    }

    private struct PublicationReplacementCountEvent: Decodable {
        let type: String
        let revisionId: String
        let status: String?
        let counts: [String: Int]?
    }

    /// Streams per-rule replacement match counts from the server.
    /// Returns `nil` only when the endpoint is absent (older server), signaling local fallback.
    func countReplacementMatches(
        content: ReadingContent,
        rules: [[String: Any]]
    ) async throws -> PublicationReplacementCountResult? {
        let scope = try readingScope(content)
        let parameters: [String: Any] = [
            "revisionId": scope.revision,
            "rules": rules,
        ]
        var request = try request(["books", scope.book, "reader", "replacement-counts"])
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: parameters)
        let (bytes, response) = try await session.bytes(for: request)
        defer { bytes.task.cancel() }
        if let http = response as? HTTPURLResponse, http.statusCode == 404,
           http.mimeType != "application/json" { return nil }
        try check(response)
        var result: PublicationReplacementCountResult?
        for try await line in bytes.lines {
            try Task.checkCancellation()
            guard !line.isEmpty else { continue }
            let event = try JSONDecoder().decode(PublicationReplacementCountEvent.self, from: Data(line.utf8))
            guard event.revisionId == scope.revision else { throw PublicationError.revision }
            if event.type == "progress" { continue }
            guard event.type == "terminal", result == nil else { throw ServerError.invalidResponse }
            if event.status == "canceled" { throw CancellationError() }
            let complete = event.status == "complete"
            result = PublicationReplacementCountResult(counts: complete ? (event.counts ?? [:]) : [:], complete: complete)
            break
        }
        _ = try readingScope(content)
        guard let result else { throw ServerError.invalidResponse }
        return result
    }

    private final class CachedPublicationEntry {
        let data: Data
        let mime: String

        init(data: Data, mime: String) {
            self.data = data
            self.mime = mime
        }
    }

    func publicationPlayerItem(_ entry: ServerPublicationManifest.Entry, content: ReadingContent) throws -> AVPlayerItem {
        let scope = try readingScope(content)
        let request = try request(["books", scope.book, "reader", "media"], query: [
            URLQueryItem(name: "revisionId", value: scope.revision),
            URLQueryItem(name: "path", value: entry.path)
        ])
        guard let url = request.url else { throw ServerError.address }
        let sessionCookies = cookies?.cookies(for: url)?.filter { $0.name == "bd_token" } ?? []
        let asset = AVURLAsset(url: url, options: [
            AVURLAssetHTTPCookiesKey: sessionCookies,
            AVURLAssetOverrideMIMETypeKey: entry.mediaType
        ])
        return AVPlayerItem(asset: asset)
    }

    func publicationEntry(_ entry: ServerPublicationManifest.Entry, content: ReadingContent,
                          cacheGeneration: UUID?, prefetch: Bool) async throws -> (Data, String) {
        let scope = try readingScope(content)
        let key = "\(content.positionKey):\(entry.path)" as NSString
        let cache = ReaderContentCache.shared
        let accountKey = ReadingContent.hash([baseURL.absoluteString, accountID ?? ""])
        let bookKey = ReadingContent.hash([scope.book])
        let entryKey = ReadingContent.hash([entry.path])
        if let cacheGeneration,
           let cached = await cache.entry(scope: accountKey, book: bookKey, revision: scope.revision,
                                          key: entryKey, generation: cacheGeneration) {
            try Task.checkCancellation()
            _ = try readingScope(content)
            return cached
        }
        if let cached = publicationEntries.object(forKey: key) { return (cached.data, cached.mime) }
        if prefetch, (await cache.hasSpace(for: entry.size)) == false { throw CancellationError() }
        let useMedia = entry.isMedia && entry.size > ServerPublicationManifest.Entry.entryLimit
        let request = try request(["books", scope.book, "reader", useMedia ? "media" : "entry"], query: [
            URLQueryItem(name: "revisionId", value: scope.revision),
            URLQueryItem(name: "path", value: entry.path)
        ])
        if useMedia {
            guard entry.size <= ReadingPublication.maxFileSize else { throw PublicationError.size }
            let (file, response) = try await session.download(for: request)
            defer { try? FileManager.default.removeItem(at: file) }
            try Task.checkCancellation()
            _ = try readingScope(content)
            let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
            try check(response, data: size <= 64 * 1024 ? try Data(contentsOf: file) : nil)
            guard size == entry.size else { throw ServerError.invalidResponse }
            return (try Data(contentsOf: file, options: .alwaysMapped), response.mimeType ?? entry.mediaType)
        }
        let (data, response) = try await requestScheduler.data(for: request, priority: .foreground, using: session)
        try Task.checkCancellation()
        _ = try readingScope(content)
        try check(response, data: data)
        let mime = response.mimeType ?? entry.mediaType
        if !entry.isMedia, data.count <= 4 * 1024 * 1024 {
            publicationEntries.setObject(CachedPublicationEntry(data: data, mime: mime), forKey: key, cost: data.count)
        }
        if let cacheGeneration, data.count <= ServerPublicationManifest.Entry.entryLimit {
            Task {
                await cache.storeEntry(scope: accountKey, book: bookKey, revision: scope.revision,
                                       key: entryKey, data: data, mime: mime, generation: cacheGeneration)
            }
        }
        return (data, mime)
    }

    func downloadPublication(for book: ServerBook, content: ReadingContent) async throws -> ReadingPublication {
        guard (book.size ?? 0) <= ReadingPublication.maxFileSize else { throw PublicationError.size }
        let file = try await downloadPublicationFile(content: content)
        defer { try? FileManager.default.removeItem(at: file) }
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: false)
        let input = directory.appendingPathComponent("book.epub")
        do {
            try FileManager.default.moveItem(at: file, to: input)
        } catch {
            try? FileManager.default.removeItem(at: directory)
            throw error
        }
        return ReadingPublication(title: book.title, author: book.displayAuthor, input: input, content: content,
            temporaryDirectory: directory, readStatus: book.readStatus, format: book.format, coverKey: book.coverKey,
            ideaLibraryID: book.ideaLibraryID, ideaListingID: book.ideaListingID)
    }

    func downloadPublicationFile(content: ReadingContent) async throws -> URL {
        let scope = try readingScope(content)
        let (file, response) = try await session.download(for: request(["books", scope.book, "file"], query: [
            URLQueryItem(name: "reader", value: "1"), URLQueryItem(name: "revisionId", value: scope.revision)
        ]))
        do {
            try Task.checkCancellation()
            _ = try readingScope(content)
            try check(response)
            guard response.mimeType == "application/epub+zip" else { throw ServerError.invalidResponse }
            let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
            guard size > 0, size <= ReadingPublication.maxFileSize else { throw PublicationError.size }
            return file
        } catch {
            try? FileManager.default.removeItem(at: file)
            throw error
        }
    }

    private nonisolated struct ReaderAccountSettings: Decodable {
        let readingConfig: String?
        let customThemes: String?
        let fontOrder: [String]?
        let fontPreferences: [String: ReaderTheme.FontPreference]?
    }

    func updateReaderFontOrder(_ ids: [String], account: ServerAccount) async throws {
        guard self.account == account else { throw CancellationError() }
        let updated: ReaderAccountSettings = try await readingMutation("PUT", ["settings"], ["fontOrder": ids])
        guard self.account == account else { throw CancellationError() }
        guard let order = updated.fontOrder else { throw ServerError.invalidResponse }
        var cached = cachedReaderTheme(account: account) ?? ReaderTheme()
        cached.accountFontOrder = order
        try saveCachedReaderTheme(cached, account: account)
    }

    func updateFontPreference(_ id: String, name: String?, enabled: Bool?, availability: String?, account: ServerAccount) async throws {
        guard name != nil || enabled != nil || availability != nil else { return }
        let previous = fontPreferenceWrite
        let write = Task {
            _ = await previous?.result
            guard self.account == account else { throw CancellationError() }
            if let availability {
                struct FontScope: Decodable { let scope: String }
                guard accountInfo?.role == "owner" else { throw ServerError.status(403) }
                let saved: FontScope = try await readingMutation("PATCH", ["fonts", id, "scope"], ["scope": availability])
                guard self.account == account else { throw CancellationError() }
                var cached = cachedReaderTheme(account: account) ?? ReaderTheme()
                if saved.scope == "instance" {
                    cached.instanceFontIDs = (cached.instanceFontIDs ?? []).union([id])
                } else {
                    cached.instanceFontIDs?.remove(id)
                }
                try saveCachedReaderTheme(cached, account: account)
            }
            guard name != nil || enabled != nil else { return }
            let current: ReaderAccountSettings = try await get(["settings"])
            guard self.account == account else { throw CancellationError() }
            var values = current.fontPreferences ?? [:]
            if let enabled { values[id, default: .init()].enabled = enabled }
            if let name { values[id, default: .init()].displayName = name }
            let payload = try JSONSerialization.jsonObject(with: JSONEncoder().encode(values))
            let updated: ReaderAccountSettings = try await readingMutation("PUT", ["settings"], ["fontPreferences": payload])
            guard self.account == account else { throw CancellationError() }
            var cached = cachedReaderTheme(account: account) ?? ReaderTheme()
            cached.fontPreferences = updated.fontPreferences ?? [:]
            if cached.fontPreferences?[id]?.enabled == false {
                cached.availableFonts.removeAll { $0 == id }
            } else if cached.availableFontNames?[id] != nil, !cached.availableFonts.contains(id) {
                cached.availableFonts.append(id)
            }
            try saveCachedReaderTheme(cached, account: account)
        }
        fontPreferenceWrite = write
        try await write.value
    }

    func cachedReaderTheme(for content: ReadingContent) -> ReaderTheme? {
        guard let account else { return nil }
        if case .server = content, (try? readingScope(content)) == nil { return nil }
        let cached = cachedReaderTheme(account: account)
        return (cached ?? ReaderTheme()).withDeviceSettings(for: content, account: account)
    }

    func readerTheme(for content: ReadingContent, offline: Bool = false) async -> ReaderTheme? {
        if offline { return cachedReaderTheme(for: content) }
        guard let account else { return nil }
        if case .server = content, (try? readingScope(content)) == nil { return nil }
        let cached = cachedReaderTheme(account: account)
        var theme = cached ?? ReaderTheme()
        var connected = true
        var fontOrder: [String] = []
        var disabledFonts: Set<String> = []
        struct Font: Decodable {
            let id: String
            let family: String?
            let name: String?
            let scope: String?
            let mine: Bool?
        }

        async let settingsResult: Result<ReaderAccountSettings, Error> = {
            do { return .success(try await self.get(["settings"])) }
            catch { return .failure(error) }
        }()
        async let instanceThemesResult: Result<String?, Error> = {
            do { return .success(try await self.routeJSON(["reading-themes", "instance"])) }
            catch { return .failure(error) }
        }()
        async let fontsResult: Result<[Font], Error> = {
            do { return .success(try await self.get(["fonts"])) }
            catch { return .failure(error) }
        }()

        let (fetchedSettings, fetchedInstanceThemes, fetchedFonts) = await (settingsResult, instanceThemesResult, fontsResult)
        guard self.account == account else { return nil }
        let current = cachedReaderTheme(account: account)

        switch fetchedSettings {
        case .success(let settings):
            theme.readingConfig = settings.readingConfig
            theme.customThemes = settings.customThemes
            theme.fontPreferences = current?.fontPreferences == cached?.fontPreferences
                ? (settings.fontPreferences ?? [:]) : current?.fontPreferences
            theme.accountFontOrder = settings.fontOrder
            fontOrder = settings.fontOrder ?? []
            disabledFonts = Set((theme.fontPreferences ?? [:]).filter { $0.value.enabled == false }.keys)
        case .failure(let error) where Self.isTransportFailure(error):
            connected = false
        case .failure:
            return nil
        }

        if connected {
            switch fetchedInstanceThemes {
            case .success(let value):
                theme.instanceThemes = value
            case .failure(let error) where Self.isTransportFailure(error):
                break
            case .failure:
                theme.instanceThemes = nil
            }

            switch fetchedFonts {
            case .success(let fonts):
                guard self.account == account else { return nil }
                ReadingResources.discardUnavailableFonts(for: account, available: Set(fonts.map(\.id)))
                let enabledFontIDs = fonts.map(\.id).filter { !disabledFonts.contains($0) }
                theme.availableFonts = ReaderTheme.orderedFontIDs(enabledFontIDs, using: fontOrder)
                theme.availableFontNames = Dictionary(uniqueKeysWithValues: fonts.map { ($0.id, $0.family ?? $0.name ?? $0.id) })
                theme.ownedAccountFontIDs = Set(fonts.filter { $0.mine == true }.map(\.id))
                let latestShared = current?.instanceFontIDs ?? []
                let changedScope = latestShared.symmetricDifference(cached?.instanceFontIDs ?? [])
                theme.instanceFontIDs = Set(fonts.filter {
                    changedScope.contains($0.id) ? latestShared.contains($0.id) : $0.scope == "instance"
                }.map(\.id))
            case .failure(let error) where Self.isTransportFailure(error):
                theme.availableFonts.removeAll { disabledFonts.contains($0) }
            case .failure:
                theme.availableFonts = []
                theme.availableFontNames = nil
                theme.ownedAccountFontIDs = nil
                theme.instanceFontIDs = nil
            }

            guard self.account == account else { return nil }
            if current?.customThemes != cached?.customThemes { theme.customThemes = current?.customThemes }
            if current?.readingConfig != cached?.readingConfig { theme.readingConfig = current?.readingConfig }
            if current?.accountFontOrder != cached?.accountFontOrder { theme.accountFontOrder = current?.accountFontOrder }
            try? saveCachedReaderTheme(theme, account: account)
        } else if let current {
            theme = current
        }
        guard self.account == account else { return nil }
        return theme.withDeviceSettings(for: content, account: account)
    }

    @discardableResult
    func updateReaderConfig(_ edit: (inout [String: Any]) throws -> Void) async throws -> String {
        guard let account else { throw ServerError.status(401) }
        for attempt in 0..<3 {
            let settings: ReaderAccountSettings = try await get(["settings"])
            var config = try ReaderTheme.configObject(settings.readingConfig)
            try edit(&config)
            guard self.account == account else { throw ServerError.status(403) }
            let previousTheme = cachedReaderTheme(account: account)
            let payload: [String: Any] = [
                "readingConfig": try ReaderTheme.serialize(config),
                "expectedReadingConfig": settings.readingConfig.map { $0 as Any } ?? NSNull(),
            ]
            do {
                let settings: ReaderAccountSettings = try await readingMutation("PUT", ["settings"], payload)
                guard self.account == account, let updated = settings.readingConfig else { throw ServerError.invalidResponse }
                let cached = cachedReaderTheme(account: account)
                var theme = cached ?? ReaderTheme()
                theme.readingConfig = updated
                if cached?.customThemes == previousTheme?.customThemes { theme.customThemes = settings.customThemes }
                try? saveCachedReaderTheme(theme, account: account)
                return updated
            } catch let error as ServerError where error.httpStatus == 409 && attempt < 2 {
                continue
            }
        }
        throw ServerError.status(409)
    }

    func readerThemeCacheKey(_ account: ServerAccount) -> String {
        "bookdock.reader.account." + ReadingContent.hash([account.instance.absoluteString, account.id])
    }

    private func readerThemeCacheURL(for account: ServerAccount) -> URL {
        let caches = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
        let scope = ReadingContent.hash([account.instance.absoluteString, account.id])
        return caches.appendingPathComponent("ReaderThemes", isDirectory: true)
            .appendingPathComponent(scope + ".json")
    }

    func cachedReaderTheme(account: ServerAccount) -> ReaderTheme? {
        let url = readerThemeCacheURL(for: account)
        if let data = try? Data(contentsOf: url),
           let theme = try? JSONDecoder().decode(ReaderTheme.self, from: data) {
            return theme
        }
        let legacyKey = readerThemeCacheKey(account)
        if let legacy = UserDefaults.standard.data(forKey: legacyKey),
           let theme = try? JSONDecoder().decode(ReaderTheme.self, from: legacy) {
            try? saveCachedReaderTheme(theme, account: account)
            return theme
        }
        return nil
    }

    func saveCachedReaderTheme(_ theme: ReaderTheme, account: ServerAccount) throws {
        let url = readerThemeCacheURL(for: account)
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        try JSONEncoder().encode(theme).write(to: url, options: .atomic)
        UserDefaults.standard.removeObject(forKey: readerThemeCacheKey(account))
    }

    func readerThemeResource(kind: String, id: String, offline: Bool = false) async throws -> ReaderThemeResource {
        guard let account, id.range(of: "^[A-Za-z0-9_-]{1,100}$", options: .regularExpression) != nil else {
            throw ServerError.invalidResponse
        }
        let route: [String]
        let mimeTypes: Set<String>
        let destination: URL
        let isFont = kind == "font"
        switch kind {
        case "image":
            route = ["reading-themes", "assets", id]
            mimeTypes = ["image/png", "image/jpeg", "image/webp"]
            destination = URL.cachesDirectory.appendingPathComponent("ReaderAppearance", isDirectory: true)
                .appendingPathComponent(ReadingContent.hash([account.instance.absoluteString, account.id, kind, id]))
        case "font":
            try requireAvailableFont(id, account: account)
            route = ["fonts", id, "file"]
            mimeTypes = ["font/ttf", "font/otf", "font/woff", "font/woff2"]
            destination = ReadingResources.downloadedFontsDirectory(for: account).appending(component: id + ".plist")
        default: throw ServerError.invalidResponse
        }

        if isFont, let cached = try? readThemeResource(at: destination) { return cached }
        if isFont, let uploaded = try? ReadingResources.uploadedFont(id, account: account) { return uploaded }
        if !offline {
            do {
                let (file, response) = try await session.download(for: request(route))
                defer { try? FileManager.default.removeItem(at: file) }
                try check(response)
                guard self.account == account, let mime = response.mimeType, mimeTypes.contains(mime) else {
                    throw ServerError.invalidResponse
                }
                if isFont { try requireAvailableFont(id, account: account) }
                let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
                guard size > 0, size <= (kind == "image" ? 20 * 1024 * 1024 : 100 * 1024 * 1024) else {
                    throw PublicationError.size
                }
                let asset = ReaderThemeResource(mime: mime, data: try Data(contentsOf: file, options: .mappedIfSafe))
                do {
                    var folder = destination.deletingLastPathComponent()
                    try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
                    if isFont {
                        var flags = URLResourceValues()
                        flags.isExcludedFromBackup = true
                        try folder.setResourceValues(flags)
                    }
                    let encoder = PropertyListEncoder()
                    encoder.outputFormat = .binary
                    try encoder.encode(asset).write(to: destination, options: .atomic)
                } catch {
                    if isFont { throw error }
                }
                return asset
            } catch where Self.isTransportFailure(error) {
                // Previously authorized resources stay available with the offline theme.
            } catch {
                try? FileManager.default.removeItem(at: destination)
                throw error
            }
        }
        guard self.account == account else { throw ServerError.status(403) }
        return try readThemeResource(at: destination)
    }

    private func requireAvailableFont(_ id: String, account: ServerAccount) throws {
        let catalog = cachedReaderTheme(account: account)
        guard self.account == account, catalog?.availableFonts.contains(id) == true else {
            throw ServerError.status(403)
        }
    }

    private func readThemeResource(at url: URL) throws -> ReaderThemeResource {
        try PropertyListDecoder().decode(ReaderThemeResource.self, from: Data(contentsOf: url, options: .mappedIfSafe))
    }

    func currentInstanceThemes() async throws -> [String: Any] {
        let raw = try await routeJSON(["reading-themes", "instance"])
        guard let library = try ReadingResources.instanceThemeLibrary(raw) else { throw ServerError.invalidResponse }
        return try ReadingResources.themeLibraryObject(library)
    }

    private func routeJSON(_ route: [String], field: String? = nil) async throws -> String? {
        let (data, response) = try await session.data(for: request(route))
        try check(response)
        guard let responseBody = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              let envelope = responseBody["data"] as? [String: Any] else { throw ServerError.invalidResponse }
        let value = field.flatMap { envelope[$0] as? [String: Any] } ?? (field == nil ? envelope : nil)
        guard let value, JSONSerialization.isValidJSONObject(value) else { return nil }
        return String(data: try JSONSerialization.data(withJSONObject: value), encoding: .utf8)
    }

    func acknowledgeReadRevision(_ content: ReadingContent) async throws {
        let scope = try readingScope(content)
        struct Receipt: Decodable { let revisionId: String }
        let receipt: Receipt = try await readingMutation("PUT", ["books", scope.book, "read-revision"],
                                                         ["revisionId": scope.revision])
        guard receipt.revisionId == scope.revision else { throw ServerError.invalidResponse }
    }

    @discardableResult
    func requireReadingSync() async throws -> Int {
        let health: Health = try await get(["health"])
        guard health.ok, let version = health.readingSyncVersion, version >= 1 else { throw ServerError.syncUnsupported }
        return version
    }

    func readingData(_ content: ReadingContent) async throws -> (ReaderProgress?, [ReaderMark], [ReaderTime]) {
        async let progress = readingProgress(content)
        let (marks, sessions) = try await readingRecords(content)
        return try await (progress, marks, sessions)
    }

    func readingRecords(_ content: ReadingContent) async throws -> ([ReaderMark], [ReaderTime]) {
        let scope = try readingScope(content)
        async let marks = readingMarks(content)
        async let sessions = readingTimes(book: scope.book)
        return try await (marks, sessions)
    }

    func readingMarks(_ content: ReadingContent) async throws -> [ReaderMark] {
        let scope = try readingScope(content)
        return try await get(["annotations", "book", scope.book])
    }

    func readingProgress(_ content: ReadingContent) async throws -> ReaderProgress? {
        let scope = try readingScope(content)
        return try await get(["progress", scope.book], query: [URLQueryItem(name: "expectedUserId", value: accountID)])
    }

    func prefetchReaderProgress(for book: ServerBook) async {
        guard let account, let content = try? readingContent(for: book, accountID: account.id) else { return }
        let key = content.positionKey
        if readerEntryProgress?.key != key {
            readerEntryProgress = (key, SessionReadCache(maxAge: .seconds(10)))
        }
        _ = try? await readerOpeningProgress(content)
    }

    func readerOpeningProgress(_ content: ReadingContent) async throws -> ReaderProgress? {
        if let entry = readerEntryProgress, entry.key == content.positionKey {
            return try await sessionRead(entry.cache, force: false) { try await self.readingProgress(content) }
        }
        return try await readingProgress(content)
    }

    func createMark(_ mark: ReaderMark, content: ReadingContent, requestID: String? = nil,
                    images: IdeaImageAssociation? = nil) async throws -> ReaderMark {
        let scope = try readingScope(content)
        var body: [String: Any] = [
            "type": mark.type.rawValue, "revisionId": scope.revision, "cfiRange": mark.cfiRange ?? "",
            "text": mark.text, "style": mark.style, "color": mark.color
        ]
        body["cfiAnchor"] = mark.cfiAnchor
        body["chapter"] = mark.chapter
        body["chapterHref"] = mark.chapterHref
        body["contextText"] = mark.contextText
        body["note"] = mark.note
        if mark.type == .note {
            body["requestId"] = requestID
            body["visibility"] = mark.visibility?.rawValue ?? "private"
        }
        body["imageIds"] = images?.files.map(\.id)
        body["draftId"] = images?.draftID
        body["expectedUserId"] = accountID
        return try await readingMutation("POST", ["annotations", "book", scope.book], body)
    }

    func editMark(_ mark: ReaderMark, content: ReadingContent, images: IdeaImageAssociation? = nil) async throws -> ReaderMark {
        _ = try readingScope(content)
        var fields: [String: Any] = mark.type == .note ? ["note": mark.note ?? ""] : ["text": mark.text]
        if mark.type == .highlight {
            fields["style"] = mark.style
            fields["color"] = mark.color
        }
        if mark.type == .note { fields["visibility"] = mark.visibility?.rawValue }
        fields["imageIds"] = images?.files.map(\.id)
        fields["draftId"] = images?.draftID
        return try await readingMutation("PUT", ["annotations", mark.id], fields)
    }

    @discardableResult
    func deleteMark(_ markID: String, content: ReadingContent) async throws -> CatalogUndo? {
        _ = try readingScope(content)
        let receipt: CatalogReceipt<ServiceJSON> = try await catalogMutation("DELETE", ["annotations", markID], [:])
        return receipt.undo
    }

    func batchDeleteAnnotations(_ ids: [String]) async throws -> CatalogReceipt<CatalogBatchResult> {
        try await catalogMutation("POST", ["annotations", "batch-delete"], ["ids": ids])
    }

    func saveProgress(_ anchor: ReaderAnchor, content: ReadingContent, expectedUpdatedAt: Int?, requestID: String) async throws -> ReaderProgress {
        let scope = try readingScope(content)
        guard let accountID, let fraction = anchor.fraction else { throw ServerError.invalidResponse }
        let progress: ReaderProgress = try await readingMutation("PUT", ["progress", scope.book], [
            "expectedUserId": accountID, "revisionId": scope.revision, "cfi": anchor.cfi,
            "expectedUpdatedAt": expectedUpdatedAt.map { $0 as Any } ?? NSNull(), "requestId": requestID,
            "contentCfi": anchor.cfi, "fraction": fraction, "percent": fraction * 100,
            "chapter": anchor.chapter ?? ""
        ])
        if readerEntryProgress?.key == content.positionKey { readerEntryProgress = nil }
        if warmedReaderOpening?.book == scope.book {
            warmedReaderOpening?.cache.invalidate(discard: true)
            warmedReaderOpening = nil
        }
        return progress
    }

    func setReadStatus(_ status: ReaderReadStatus, content: ReadingContent) async throws {
        let scope = try readingScope(content)
        let _: ServerBook = try await readingMutation("PATCH", ["books", scope.book], ["readStatus": status.rawValue])
    }

    func addReadingTime(_ time: ReaderTime, timezone: String, content: ReadingContent,
                        replaceSessionIds: [String] = []) async throws {
        let scope = try readingScope(content)
        guard let accountID, let started = time.startedAt, let ended = time.endedAt else {
            throw ServerError.invalidResponse
        }
        struct Receipt: Decodable {}
        var body: [String: Any] = [
            "expectedUserId": accountID, "revisionId": scope.revision, "bookId": scope.book,
            "requestId": time.id, "source": replaceSessionIds.isEmpty ? "manual" : "retroactive", "date": time.date, "timezone": timezone,
            "durationSeconds": time.durationSeconds, "startedAt": started, "endedAt": ended,
            "continuous": time.fragments == nil, "replaceSessionIds": replaceSessionIds
        ]
        body["fragments"] = try time.fragments.map { try JSONSerialization.jsonObject(with: JSONEncoder().encode($0)) }
        body["coverage"] = time.coverage
        body["startFraction"] = time.startFraction
        body["endFraction"] = time.endFraction
        body["startCfi"] = time.startCfi
        body["endCfi"] = time.endCfi
        let _: Receipt = try await readingMutation("POST", ["reading-records"], body)
        invalidateReadingBookOverview(for: content)
    }

    func addAutomaticReadingTime(_ time: ReaderTime, deviceID: String, content: ReadingContent) async throws -> ReaderTime? {
        let scope = try readingScope(content)
        guard let accountID, let zone = time.timezone, let start = time.startedAt, let end = time.endedAt,
              let from = time.startFraction, let to = time.endFraction, let fragments = time.fragments else {
            throw ServerError.invalidResponse
        }
        enum Receipt: Decodable {
            case skipped, accepted(ReaderTime)
            init(from decoder: Decoder) throws {
                struct Skip: Decodable { let skipped: Bool? }
                if try Skip(from: decoder).skipped == true { self = .skipped }
                else { self = .accepted(try ReaderTime(from: decoder)) }
            }
        }
        var body: [String: Any] = [
            "expectedUserId": accountID, "revisionId": scope.revision, "bookId": scope.book,
            "requestId": time.id, "deviceId": deviceID, "source": "auto", "date": time.date, "timezone": zone,
            "durationSeconds": time.durationSeconds, "startedAt": start, "endedAt": end,
            "startFraction": from, "endFraction": to, "coverage": time.coverage ?? [],
            "fragments": fragments.map { ["startedAt": $0.startedAt, "endedAt": $0.endedAt] }
        ]
        body["startCfi"] = time.startCfi
        body["endCfi"] = time.endCfi
        let receipt: Receipt = try await readingMutation("POST", ["reading-records"], body,
            query: [URLQueryItem(name: "receipt", value: "session")])
        switch receipt {
        case .skipped: return nil
        case .accepted(let accepted):
            invalidateReadingBookOverview(for: content)
            guard accepted.source == "auto", accepted.fragments != nil else { throw ServerError.syncUnsupported }
            return accepted
        }
    }

    func claimReadingTimer(deviceID: String, activityAt: Int, manual: Bool) async throws -> Bool {
        guard let accountID else { throw ServerError.status(401) }
        struct Claim: Decodable { let granted: Bool }
        let claim: Claim = try await readingMutation("POST", ["reading-records", "claim"], [
            "expectedUserId": accountID, "deviceId": deviceID, "activityAt": activityAt,
            "mode": manual ? "manual" : "auto", "explicit": manual
        ])
        return claim.granted
    }

    func releaseReadingTimer(deviceID: String, activityAt: Int) async throws {
        guard let accountID else { throw ServerError.status(401) }
        struct Release: Decodable { let ok: Bool }
        let _: Release = try await readingMutation("POST", ["reading-records", "release"], [
            "expectedUserId": accountID, "deviceId": deviceID, "activityAt": activityAt
        ])
    }

    func readingTimes(book: String) async throws -> [ReaderTime] {
        struct Page: Decodable { let items: [ReaderTime] }
        let page: Page = try await get(["reading-records", "book", book, "sessions"])
        return page.items
    }

    func archiveBooks(matching filter: ArchiveBookQuery = .init()) async throws -> [ServerArchiveBook] {
        struct ArchiveBooksPage: Decodable {
            let entries: [ServerArchiveBook]
            let hasMore: Bool
        }
        let originalAccount = account
        var result: [ServerArchiveBook] = []
        var page = 1
        while true {
            try Task.checkCancellation()
            guard account == originalAccount else { throw CancellationError() }
            let response: ArchiveBooksPage = try await get(
                ["archive", "books"], query: filter.queryItems + pagination(page)
            )
            guard account == originalAccount else { throw CancellationError() }
            result.append(contentsOf: response.entries)
            if !response.hasMore || response.entries.isEmpty { return result }
            page += 1
        }
    }

    struct ServerArchiveRecords: Decodable {
        let annotations: [ServerArchiveAnnotation]
        let reviews: [InstanceReview]?
    }

    func bookShare(versionID: String, libraryID: String? = nil) async throws -> BookShareLink? {
        let query = libraryID.map { [URLQueryItem(name: "libraryId", value: $0)] } ?? []
        let link: BookShareLink? = try await get(["book-shares", "books", versionID], query: query)
        return link
    }

    func createBookShare(versionID: String, libraryID: String? = nil, duration: BookShareDuration, replace: Bool = false) async throws -> BookShareLink {
        var body: [String: Any] = ["duration": duration.rawValue, "replace": replace]
        if let libraryID { body["libraryId"] = libraryID }
        let link: BookShareLink = try await readingMutation("POST", ["book-shares", "books", versionID], body)
        return link
    }

    func revokeBookShare(versionID: String, libraryID: String? = nil) async throws {
        let query = libraryID.map { [URLQueryItem(name: "libraryId", value: $0)] } ?? []
        let _: BookShareLink? = try await readingMutation("DELETE", ["book-shares", "books", versionID], [:], query: query)
    }

    func archiveChapters(bookID: String) async throws -> [ArchiveChapter] {
        try await interactionRead(["books", bookID, "chapters"])
    }

    func archiveBookRecords(bookVersionID: String, scope: ArchiveDateScope = .init()) async throws -> ServerArchiveRecords {
        try await interactionRead(["archive", "books", bookVersionID], query: scope.queryItems)
    }

    func readingScope(_ content: ReadingContent) throws -> (book: String, revision: String) {
        guard case let .server(instance, user, book, revision) = content, instance == baseURL, user == accountID else {
            throw ServerError.status(403)
        }
        return (book, revision)
    }

    func readingMutation<Value: Decodable>(_ method: String, _ route: [String], _ body: [String: Any], query: [URLQueryItem] = []) async throws -> Value {
        var request = try request(route, query: query)
        request.httpMethod = method
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: body)
        return try await decode(Envelope<Value>.self, request).data
    }

    private func pagination(_ page: Int) -> [URLQueryItem] {
        [URLQueryItem(name: "page", value: String(page)), URLQueryItem(name: "pageSize", value: "50")]
    }

    func request(_ route: [String], query: [URLQueryItem] = []) throws -> URLRequest {
        var url = baseURL.appendingPathComponent("api").appendingPathComponent("v1")
        for segment in route {
            guard !segment.contains("/"), !segment.contains("\\"), segment != ".", segment != ".." else {
                throw ServerError.invalidResponse
            }
            url.appendPathComponent(segment)
        }
        guard var components = URLComponents(url: url, resolvingAgainstBaseURL: false) else { throw ServerError.address }
        components.queryItems = query.isEmpty ? nil : query
        guard let endpoint = components.url else { throw ServerError.address }
        return URLRequest(url: endpoint)
    }

    func get<Value: Decodable>(_ route: [String], query: [URLQueryItem] = [], priority: RequestPriority = .interactive) async throws -> Value {
        try await decode(Envelope<Value>.self, request(route, query: query), priority: priority).data
    }

    func decode<Value: Decodable>(_ type: Value.Type, _ request: URLRequest, priority: RequestPriority = .interactive) async throws -> Value {
        let (data, response) = try await requestScheduler.data(for: request, priority: priority, using: session)
        try check(response, data: data)
        return try JSONDecoder().decode(type, from: data)
    }

    func check(_ response: URLResponse, data: Data? = nil) throws {
        guard let response = response as? HTTPURLResponse else { throw ServerError.invalidResponse }
        guard (200..<300).contains(response.statusCode) else {
            struct Failure: Decodable {
                struct Payload: Decodable { let code: String; let message: String }
                let error: Payload
            }
            if let data, let failure = try? JSONDecoder().decode(Failure.self, from: data) {
                var detailsData: Data?
                if let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                   let errObj = root["error"] as? [String: Any],
                   let detailsObj = errObj["details"],
                   JSONSerialization.isValidJSONObject(detailsObj),
                   let raw = try? JSONSerialization.data(withJSONObject: detailsObj) {
                    detailsData = raw
                }
                throw ServerError.api(response.statusCode, code: failure.error.code, message: failure.error.message, details: detailsData)
            }
            throw ServerError.status(response.statusCode)
        }
        try? saveSession(ifActive: true)
    }

    static func isTransportFailure(_ error: Error) -> Bool {
        guard let error = error as? URLError else { return false }
        return [.notConnectedToInternet, .networkConnectionLost, .cannotConnectToHost,
                .cannotFindHost, .dnsLookupFailed, .timedOut, .internationalRoamingOff,
                .dataNotAllowed, .cannotLoadFromNetwork, .secureConnectionFailed,
                .serverCertificateHasBadDate, .serverCertificateUntrusted,
                .serverCertificateHasUnknownRoot, .serverCertificateNotYetValid,
                .clientCertificateRejected, .clientCertificateRequired].contains(error.code)
    }

    static func isCancellation(_ error: Error) -> Bool {
        if error is CancellationError { return true }
        if let urlError = error as? URLError, urlError.code == .cancelled { return true }
        let nsError = error as NSError
        return nsError.domain == NSURLErrorDomain && nsError.code == NSURLErrorCancelled
    }

    static func userFacingMessage(for error: Error) -> String {
        if isTransportFailure(error) {
            return bookDockText("网络连接异常，请检查网络或服务器设置后重试。")
        }
        if let decodingError = error as? DecodingError {
            #if DEBUG
            print("[BookDockServer] DecodingError: \(decodingError)")
            return "\(bookDockText("数据格式不匹配，无法读取响应。")) (\(decodingError))"
            #else
            _ = decodingError
            return bookDockText("数据格式不匹配，无法读取响应。")
            #endif
        }
        return error.localizedDescription
    }

    private final class RedirectGuard: NSObject, URLSessionTaskDelegate {
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                        newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
            completionHandler(nil)
        }
    }
}

enum ServerError: LocalizedError {
    case address, invalidResponse, syncUnsupported, themePublicationUnsupported, status(Int)
    case api(Int, code: String, message: String, details: Data? = nil)

    var httpStatus: Int? {
        switch self {
        case .status(let status), .api(let status, _, _, _): return status
        default: return nil
        }
    }

    var code: String? {
        if case .api(_, let code, _, _) = self { return code }
        return nil
    }

    var deniesAccess: Bool { httpStatus == 401 || httpStatus == 403 }

    var detailsData: Data? {
        if case .api(_, _, _, let details) = self { return details }
        return nil
    }

    func decodeDetails<T: Decodable>(_ type: T.Type) -> T? {
        guard let detailsData else { return nil }
        return try? JSONDecoder().decode(type, from: detailsData)
    }

    var errorDescription: String? {
        switch self {
        case .address: return bookDockText("请输入有效的 HTTP 或 HTTPS 实例地址。")
        case .invalidResponse: return bookDockText("实例返回的数据不符合 BookDock 契约。")
        case .syncUnsupported: return bookDockText("此实例尚不支持安全的离线回传。待同步记录已保留。")
        case .themePublicationUnsupported: return bookDockText("请升级服务器后再发布主题。")
        case .status(let status): return bookDockText("服务器请求失败（HTTP \(status)）。")
        case .api(_, _, let message, _): return message
        }
    }
}

extension BookDockServer {
    @MainActor
    func translationPreferences(force: Bool = false) async throws -> InstanceTranslationPreferences {
        try await sessionRead(translationPrefsCache, force: force) {
            try await self.get(["translation", "config"])
        }
    }

    func saveTranslationPreferences(_ preferences: InstanceTranslationPreferences, for account: ServerAccount) async throws -> InstanceTranslationPreferences {
        let payload = try JSONSerialization.jsonObject(with: JSONEncoder().encode(preferences)) as? [String: Any]
        guard let payload else { throw ServerError.invalidResponse }
        let previous = translationPreferenceWrite
        let write = Task {
            _ = await previous?.result
            guard self.account == account else { throw CancellationError() }
            let saved: InstanceTranslationPreferences = try await readingMutation("PUT", ["translation", "config"], payload)
            guard self.account == account else { throw CancellationError() }
            self.translationPrefsCache.store(saved)
            return saved
        }
        translationPreferenceWrite = write
        return try await write.value
    }

    func translate(_ selection: ReaderAnchor, content: ReadingContent, preferences: InstanceTranslationPreferences,
                   account: ServerAccount, destinationID: String?,
                   onUpdate: (InstanceTranslationUpdate) -> Void) async throws -> String {
        struct Event: Decodable { let type: String; let text: String?; let code: String?; let message: String? }
        try Task.checkCancellation()
        guard self.account == account else { throw CancellationError() }
        let text = try ReaderTranslation.text(for: selection)
        var body: [String: Any] = [
            "text": text, "targetLang": preferences.targetLang,
            "channel": ["kind": "ai", "modelId": preferences.channel.modelId.map { $0 as Any } ?? NSNull()]
        ]
        if preferences.channel.modelId != nil {
            guard let destinationID else { throw ReaderServiceError.unavailable }
            body["destinationId"] = destinationID
        }
        var route = "selected-text"
        if case .server = content {
            body["bookId"] = try readingScope(content).book
            route = "translate"
        }
        let request = try readerServiceRequest(["translation", route], body: body)
        guard (request.httpBody?.count ?? 0) <= 64 * 1024 else { throw ReaderServiceError.invalidInput }
        let (bytes, response) = try await session.bytes(for: request)
        if let response = response as? HTTPURLResponse, !(200..<300).contains(response.statusCode) {
            var errorBody = Data()
            for try await byte in bytes {
                guard errorBody.count < 64 * 1024 else { break }
                errorBody.append(byte)
            }
            try check(response, data: errorBody)
        }
        try check(response)
        guard response.mimeType == "application/x-ndjson" else { throw ServerError.invalidResponse }
        let decoder = JSONDecoder()
        var result = ""
        for try await line in bytes.lines {
            try Task.checkCancellation()
            guard self.account == account else { throw CancellationError() }
            if line.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { continue }
            let event = try decoder.decode(Event.self, from: Data(line.utf8))
            switch event.type {
            case "delta":
                guard let text = event.text, result.utf8.count + text.utf8.count <= 1_000_000 else {
                    throw ServerError.invalidResponse
                }
                result += text
                onUpdate(InstanceTranslationUpdate(selection: selection, text: result))
            case "done":
                guard !result.isEmpty else { throw ServerError.invalidResponse }
                return result
            case "error":
                throw ReaderServiceError.instance(code: event.code ?? "AI_PROVIDER_ERROR", message: event.message ?? "")
            default:
                throw ServerError.invalidResponse
            }
        }
        throw ServerError.invalidResponse
    }

    @MainActor
    var cachedSpeechServices: [InstanceSpeechService]? {
        account != nil ? speechServicesCache.value : nil
    }

    @MainActor
    func cachedSpeechVoices(serviceID: String) -> [InstanceSpeechVoice]? {
        account != nil ? speechVoicesCache.cachedValue(for: serviceID) : nil
    }

    @MainActor
    func speechServices(force: Bool = false) async throws -> [InstanceSpeechService] {
        try await sessionRead(speechServicesCache, force: force) {
            try await self.get(["tts", "services"])
        }
    }

    func speechProviders() async throws -> [InstanceReaderServiceProvider] { try await get(["tts", "providers"]) }

    func ttsDeviceCredential(_ serviceID: String) async throws -> InstanceTTSDeviceCredential {
        try await get(["tts", "services", serviceID, "device-credential"])
    }

    @MainActor
    func speechVoices(serviceID: String, force: Bool = false) async throws -> [InstanceSpeechVoice] {
        guard let account else { throw ServerError.status(401) }
        let result = try await speechVoicesCache.read(for: serviceID, force: force) {
            let result: [InstanceSpeechVoice] = try await self.get(["tts", "services", serviceID, "voices"])
            guard self.account == account else { throw CancellationError() }
            return result
        }
        guard self.account == account, !Task.isCancelled else { throw CancellationError() }
        return result
    }

    func speech(text: String, serviceID: String?, voice: String?, rate: Double, for account: ServerAccount) async throws -> InstanceSpeechAudio {
        struct EdgeResponse: Decodable { let audioBase64: String; let boundaries: [InstanceSpeechAudio.Boundary] }
        try Task.checkCancellation()
        guard self.account == account else { throw CancellationError() }
        var body: [String: Any] = ["text": text, "rate": rate]
        body["voice"] = voice
        if let serviceID {
            body["serviceId"] = serviceID
            let (data, response) = try await session.data(for: readerServiceRequest(["tts", "speech"], body: body))
            try check(response, data: data)
            guard self.account == account, !data.isEmpty else { throw ServerError.invalidResponse }
            return InstanceSpeechAudio(data: data, boundaries: [])
        }
        let edge: EdgeResponse = try await readingMutation("POST", ["tts", "edge", "speech"], body)
        guard self.account == account, let data = Data(base64Encoded: edge.audioBase64), !data.isEmpty else {
            throw ServerError.invalidResponse
        }
        return InstanceSpeechAudio(data: data, boundaries: edge.boundaries)
    }

    func aiStatus() async throws -> InstanceAIStatus { try await get(["ai", "status"]) }

    func aiDeviceCredential(_ connectionID: String) async throws -> InstanceAIDeviceCredential {
        try await get(["ai", "connections", connectionID, "device-credential"])
    }

    func updateAIConversationSettings(_ settings: InstanceAIConversationSettings) async throws {
        let body: [String: Any] = [
            "lastUsedConversationSettings": try JSONSerialization.jsonObject(with: JSONEncoder().encode(settings)),
        ]
        let _: InstanceAIConfiguration = try await readingMutation("PATCH", ["ai", "config"], body)
        await MainActor.run {
            aiConfigCache.invalidate(discard: true)
            aiStatusCache.invalidate(discard: true)
        }
    }

    func updateAIAssistantModes(customModes: [InstanceAIMode], defaultMode: InstanceAIMode? = nil, resetDefault: Bool = false) async throws -> [InstanceAIMode] {
        var body: [String: Any] = [
            "modes": customModes.filter { !$0.builtIn }.map { ["id": $0.id, "name": $0.name, "prompt": $0.prompt] },
        ]
        if resetDefault {
            body["defaultAssistantMode"] = NSNull()
        } else if let defaultMode {
            body["defaultAssistantMode"] = ["id": "assistant", "name": defaultMode.name, "prompt": defaultMode.prompt]
        }
        let updated: InstanceAIConfiguration = try await readingMutation("PATCH", ["ai", "config"], body)
        return updated.modes
    }

    @MainActor var cachedAIConfiguration: InstanceAIConfiguration? { account == nil ? nil : aiConfigCache.value }
    @MainActor var cachedAIStatus: InstanceAIStatus? { account == nil ? nil : aiStatusCache.value }
    @MainActor var cachedTranslationPreferences: InstanceTranslationPreferences? { account == nil ? nil : translationPrefsCache.value }
    @MainActor var cachedNotifications: InteractionPage<ReaderNotification>? {
        cachedNotifications(unreadOnly: false)
    }

    @MainActor func cachedNotifications(unreadOnly: Bool) -> InteractionPage<ReaderNotification>? {
        account == nil ? nil : notificationsCache.cachedValue(for: unreadOnly)
    }

    @MainActor func cachedReaderProfileValue(userID: String) -> ReaderProfile? {
        account == nil ? nil : readerProfileCache.cachedValue(for: userID)
    }

    @MainActor func cachedReaderProfile(userID: String, force: Bool = false) async throws -> ReaderProfile {
        try await keyedSessionRead(readerProfileCache, key: userID, force: force) {
            try await self.readerProfile(userID: userID)
        }
    }

    @MainActor func cachedPersonalActivityValue(userID: String, type: PersonalActivityFilter) -> ActivityPage? {
        account == nil ? nil : personalActivityCache.cachedValue(for: "\(userID):\(type.rawValue)")
    }

    @MainActor func cachedPersonalActivity(userID: String, type: PersonalActivityFilter, force: Bool = false) async throws -> ActivityPage {
        try await keyedSessionRead(personalActivityCache, key: "\(userID):\(type.rawValue)", force: force) {
            try await self.personalActivity(userID: userID, type: type)
        }
    }

    @MainActor func invalidateProfileCaches(discard: Bool = false) {
        readerProfileCache.invalidateAll(discard: discard)
        personalActivityCache.invalidateAll(discard: discard)
        libraryActivityCache.invalidateAll(discard: discard)
    }

    @MainActor func cachedLibraryActivityValue(libraryID: String, type: LibraryActivityFilter) -> ActivityPage? {
        account == nil ? nil : libraryActivityCache.cachedValue(for: "\(libraryID):\(type.rawValue)")
    }

    @MainActor func cachedLibraryActivity(libraryID: String, type: LibraryActivityFilter, force: Bool = false) async throws -> ActivityPage {
        try await keyedSessionRead(libraryActivityCache, key: "\(libraryID):\(type.rawValue)", force: force) {
            try await self.libraryActivity(libraryID: libraryID, type: type)
        }
    }

    @MainActor func invalidateLibraryActivityCache(discard: Bool = false) {
        libraryActivityCache.invalidateAll(discard: discard)
    }

    @MainActor func cachedBookDetail(for bookID: String) -> ServerBookDetail? {
        account == nil ? nil : bookDetailCache.cachedValue(for: bookID)
    }

    @MainActor func cachedBookDetail(for bookID: String, force: Bool = false) async throws -> ServerBookDetail {
        try await keyedSessionRead(bookDetailCache, key: bookID, force: force) {
            try await self.bookDetail(for: bookID)
        }
    }

    @MainActor func invalidateBookDetailCache(for bookID: String? = nil, discard: Bool = false) {
        if let bookID {
            bookDetailCache.invalidate(for: bookID, discard: discard)
        } else {
            bookDetailCache.invalidateAll(discard: discard)
        }
    }

    @MainActor func cachedSharedWork(libraryID: String, workID: String) -> CatalogPage.Work? {
        account == nil ? nil : sharedWorkCache.cachedValue(for: "\(libraryID):\(workID)")
    }

    @MainActor func cachedSharedWork(libraryID: String, workID: String, force: Bool = false) async throws -> CatalogPage.Work {
        try await keyedSessionRead(sharedWorkCache, key: "\(libraryID):\(workID)", force: force) {
            try await self.sharedWork(libraryID: libraryID, workID: workID)
        }
    }

    @MainActor func storeSharedWorkCache(_ work: CatalogPage.Work, libraryID: String) {
        guard account != nil else { return }
        sharedWorkCache.store(work, for: "\(libraryID):\(work.id)")
    }

    @MainActor func invalidateSharedWorkCache(libraryID: String, workID: String, discard: Bool = false) {
        sharedWorkCache.invalidate(for: "\(libraryID):\(workID)", discard: discard)
        libraryActivityCache.invalidateAll(discard: discard)
    }

    @MainActor func cachedReviewContext(bookVersionID: String) -> InstanceReviewContext? {
        account == nil ? nil : reviewContextCache.cachedValue(for: "book:\(bookVersionID)")
    }

    @MainActor func cachedReviewContext(libraryID: String, libraryBookID: String) -> InstanceReviewContext? {
        account == nil ? nil : reviewContextCache.cachedValue(for: "work:\(libraryID):\(libraryBookID)")
    }

    @MainActor func cachedReviewContext(bookVersionID: String, force: Bool = false) async throws -> InstanceReviewContext {
        try await keyedSessionRead(reviewContextCache, key: "book:\(bookVersionID)", force: force) {
            try await self.reviewContext(bookVersionID: bookVersionID)
        }
    }

    @MainActor func cachedReviewContext(libraryID: String, libraryBookID: String, force: Bool = false) async throws -> InstanceReviewContext {
        try await keyedSessionRead(reviewContextCache, key: "work:\(libraryID):\(libraryBookID)", force: force) {
            try await self.reviewContext(libraryID: libraryID, libraryBookID: libraryBookID)
        }
    }

    @MainActor func invalidateReviewContextCache(discard: Bool = false) {
        reviewContextCache.invalidateAll(discard: discard)
    }

    @MainActor func recordSharedOpeningGrant(bookID: String, revision: String, ttl: Duration = .seconds(300)) {
        guard account != nil, !revision.isEmpty else { return }
        sharedOpeningGrants[bookID] = (revision, ContinuousClock.now + ttl)
    }

    @MainActor func hasFreshSharedOpeningGrant(bookID: String, revision: String?) -> Bool {
        guard account != nil, let revision, !revision.isEmpty,
              let grant = sharedOpeningGrants[bookID] else { return false }
        if grant.expiresAt <= .now {
            sharedOpeningGrants.removeValue(forKey: bookID)
            return false
        }
        return grant.revision == revision
    }

    @MainActor func clearSharedOpeningGrant(bookID: String) {
        sharedOpeningGrants.removeValue(forKey: bookID)
    }

    @MainActor
    private func keyedSessionRead<Key: Hashable, Value>(
        _ cache: KeyedSessionCache<Key, Value>,
        key: Key,
        force: Bool,
        fetch: @escaping @MainActor () async throws -> Value
    ) async throws -> Value {
        guard let account else { throw ServerError.status(401) }
        let result = try await cache.read(for: key, force: force) {
            let result = try await fetch()
            guard self.account == account else { throw CancellationError() }
            return result
        }
        guard self.account == account, !Task.isCancelled else { throw CancellationError() }
        return result
    }

    @MainActor
    func aiConfiguration(force: Bool = false) async throws -> InstanceAIConfiguration {
        try await sessionRead(aiConfigCache, force: force) { try await self.get(["ai", "config"]) }
    }

    @MainActor
    func readerAIStatus(force: Bool = false) async throws -> InstanceAIStatus {
        try await sessionRead(aiStatusCache, force: force) { try await self.aiStatus() }
    }

    @MainActor
    func aiProviders(force: Bool = false) async throws -> [InstanceReaderServiceProvider] {
        try await sessionRead(aiProvidersCache, force: force) { try await self.get(["ai", "providers"]) }
    }

    @MainActor
    func notificationInbox(unreadOnly: Bool = false, force: Bool = false) async throws -> InteractionPage<ReaderNotification> {
        try await keyedSessionRead(notificationsCache, key: unreadOnly, force: force) {
            try await self.notifications(page: 1, unreadOnly: unreadOnly)
        }
    }

    @MainActor
    private func sessionRead<Value>(_ cache: SessionReadCache<Value>, force: Bool,
                                    fetch: @escaping @MainActor () async throws -> Value) async throws -> Value {
        guard let account else { throw ServerError.status(401) }
        let result = try await cache.read(force: force) {
            let result = try await fetch()
            guard self.account == account else { throw CancellationError() }
            return result
        }
        guard self.account == account, !Task.isCancelled else { throw CancellationError() }
        return result
    }

    @MainActor
    func clearSessionReads() {
        Task { await requestScheduler.cancelAll() }
        invalidateAIReads(discard: true)
        aiProvidersCache.invalidate(discard: true)
        invalidateSpeechReads(discard: true)
        translationPrefsCache.invalidate(discard: true)
        ideaComposerCache.invalidateAll(discard: true)
        bookOverviewCache.invalidateAll(discard: true)
        invalidateNotificationInbox()
        invalidateProfileCaches(discard: true)
        bookDetailCache.invalidateAll(discard: true)
        sharedWorkCache.invalidateAll(discard: true)
        reviewContextCache.invalidateAll(discard: true)
        invalidateMetadataLookupCaches(discard: true)
        sharedOpeningGrants.removeAll()
        readerEntryProgress?.cache.invalidate(discard: true)
        readerEntryProgress = nil
        warmedReaderOpening?.cache.invalidate(discard: true)
        warmedReaderOpening = nil
    }

    @MainActor
    private func invalidateAIReads(discard: Bool = false) {
        aiConfigCache.invalidate(discard: discard)
        aiStatusCache.invalidate(discard: discard)
        aiThreadsCache.invalidateAll(discard: discard)
        aiThreadDetailCache.invalidateAll(discard: discard)
    }

    @MainActor
    private func invalidateSpeechReads(discard: Bool = false) {
        speechServicesCache.invalidate(discard: discard)
        speechVoicesCache.invalidateAll(discard: discard)
    }

    @MainActor
    func invalidateNotificationInbox() {
        notificationsCache.invalidateAll(discard: true)
    }

    @MainActor
    var cachedMetadataConfigurationValue: MetadataLookupConfiguration? {
        account != nil ? metadataConfigCache.value : nil
    }

    @MainActor
    func cachedMetadataConfiguration(force: Bool = false) async throws -> MetadataLookupConfiguration {
        try await sessionRead(metadataConfigCache, force: force) {
            try await self.metadataConfiguration()
        }
    }

    func readingImportCoverProxy(url rawURL: String) async throws -> Data {
        guard let account else { throw ServerError.status(401) }
        var req = try request(["reading-imports", "cover-proxy"], query: [URLQueryItem(name: "url", value: rawURL)])
        req.cachePolicy = .returnCacheDataElseLoad
        let (data, response) = try await session.data(for: req)
        try check(response, data: data)
        guard self.account == account, !Task.isCancelled else { throw CancellationError() }
        guard response.mimeType?.hasPrefix("image/") == true else { throw ServerError.invalidResponse }
        return data
    }

    @MainActor
    var cachedMetadataSourcesValue: [PersonalMetadataSource]? {
        account != nil ? personalMetadataSourcesCache.value : nil
    }

    @MainActor
    func cachedMetadataSources(force: Bool = false) async throws -> [PersonalMetadataSource] {
        try await sessionRead(personalMetadataSourcesCache, force: force) {
            try await self.metadataSources()
        }
    }

    @MainActor
    func cachedMetadataSourceIconValue(_ id: String) -> Data? {
        account == nil ? nil : personalMetadataSourceIconsCache.cachedValue(for: id)
    }

    @MainActor
    func cachedMetadataSourceIcon(_ id: String, force: Bool = false) async throws -> Data {
        try await keyedSessionRead(personalMetadataSourceIconsCache, key: id, force: force) {
            try await self.metadataSourceIcon(id)
        }
    }

    @MainActor
    func cachedMetadataSearch(provider: String, query: String, weReadScope: String? = nil) -> [MetadataSearchCandidate]? {
        guard account != nil else { return nil }
        let key = Self.metadataSearchCacheKey(provider: provider, query: query, weReadScope: weReadScope)
        return metadataSearchCache.cachedValue(for: key)
    }

    @MainActor
    func storeMetadataSearch(_ results: [MetadataSearchCandidate], provider: String, query: String, weReadScope: String? = nil) {
        guard account != nil else { return }
        let key = Self.metadataSearchCacheKey(provider: provider, query: query, weReadScope: weReadScope)
        metadataSearchCache.store(results, for: key)
    }

    @MainActor
    func cachedMetadataDetail(provider: String, id: String) -> MetadataSearchCandidate? {
        guard account != nil else { return nil }
        return metadataDetailCache.cachedValue(for: "\(provider):\(id)")
    }

    @MainActor
    func storeMetadataDetail(_ candidate: MetadataSearchCandidate, provider: String, id: String) {
        guard account != nil else { return }
        metadataDetailCache.store(candidate, for: "\(provider):\(id)")
    }

    private nonisolated static func metadataSearchCacheKey(provider: String, query: String, weReadScope: String?) -> String {
        "\(provider)|\(weReadScope ?? "")|\(query.trimmingCharacters(in: .whitespacesAndNewlines))"
    }

    @MainActor
    func invalidateMetadataLookupCaches(discard: Bool = false) {
        metadataConfigCache.invalidate(discard: discard)
        personalMetadataSourcesCache.invalidate(discard: discard)
        personalMetadataSourceIconsCache.invalidateAll(discard: discard)
        metadataSearchCache.invalidateAll(discard: discard)
        metadataDetailCache.invalidateAll(discard: discard)
    }

    func localAITurn(_ body: [String: Any], account: ServerAccount, delta: (String) -> Void) async throws -> String {
        guard self.account == account else { throw CancellationError() }
        var request = try readerServiceRequest(["ai", "local-turn"], body: body)
        request.setValue("text/event-stream", forHTTPHeaderField: "Accept")
        let (bytes, response) = try await session.bytes(for: request)
        defer { bytes.task.cancel() }
        guard self.account == account else { throw CancellationError() }
        if let http = response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
            var data = Data()
            for try await byte in bytes {
                if data.count >= 65536 { break }
                data.append(byte)
            }
            guard self.account == account else { throw CancellationError() }
            try check(response, data: data)
        }
        try check(response)
        guard response.mimeType == "text/event-stream" else { throw ReaderServiceError.invalidResponse }
        var event = ""
        for try await line in bytes.lines {
            try Task.checkCancellation()
            guard self.account == account else { throw CancellationError() }
            if line.hasPrefix("event:") { event = String(line.dropFirst(6)).trimmingCharacters(in: .whitespaces) }
            guard line.hasPrefix("data:") else { continue }
            let raw = String(line.dropFirst(5))
            switch event {
            case "delta":
                guard let payload = try JSONSerialization.jsonObject(with: Data(raw.utf8)) as? [String: String],
                      let text = payload["text"] else { throw ReaderServiceError.invalidResponse }
                delta(text)
            case "done": return raw
            case "error":
                let payload = try JSONSerialization.jsonObject(with: Data(raw.utf8)) as? [String: Any]
                throw ReaderServiceError.instance(code: payload?["code"] as? String ?? "AI_PROVIDER_ERROR",
                                                  message: payload?["message"] as? String ?? "")
            default: throw ReaderServiceError.invalidResponse
            }
        }
        throw ReaderServiceError.invalidResponse
    }

    func createAIJob(conversation: ReaderAIConversation, pending: ReaderAIPending, content: ReadingContent) async throws -> InstanceAIJob {
        guard let account, case let .instance(boundAccount, modelID, destinationID) = conversation.destination,
              boundAccount == account, conversation.scopeKey == content.readerAIKey else { throw ServerError.status(403) }
        let isBook: Bool
        var body: [String: Any] = ["clientRequestId": pending.id]
        var input: [String: Any] = ["modelId": modelID, "destinationId": destinationID, "prompt": pending.message.content]
        input["context"] = try JSONSerialization.jsonObject(with: JSONEncoder().encode(pending.message.context))
        switch content {
        case .server:
            isBook = true
            input["bookId"] = try readingScope(content).book
            input["threadId"] = conversation.serverThreadID
            input["enabledTools"] = pending.enabledTools
            input["readingScope"] = pending.readingScope
            if let modeID = pending.assistantModeID { input["assistantModeId"] = modeID }
            if let modePrompt = pending.assistantModePrompt { input["assistantModePrompt"] = modePrompt }
            if pending.regenerate == true { input["regenerate"] = true }
            if let editMessageID = pending.editMessageID { input["editMessageId"] = editMessageID }
        case .device:
            isBook = false
            body["scopeKey"] = conversation.scopeKey
            body["threadId"] = conversation.id
            let history = conversation.messages.suffix(12).compactMap { message -> ReaderAIMessage? in
                guard !message.content.isEmpty else { return nil }
                let text = String(decoding: message.content.utf16.prefix(8_000), as: UTF16.self)
                return ReaderAIMessage(role: message.role, content: text, context: message.context)
            }
            input["history"] = try JSONSerialization.jsonObject(with: JSONEncoder().encode(history))
        }
        if let promptID = pending.instancePromptID { input["promptId"] = promptID }
        if case .device = content {
            if let modeID = pending.assistantModeID { input["assistantModeId"] = modeID }
            if let modePrompt = pending.assistantModePrompt { input["assistantModePrompt"] = modePrompt }
        }
        body["kind"] = isBook ? "book" : "local"
        body["request"] = input
        let job: InstanceAIJob = try await readingMutation("POST", ["ai", "jobs"], body)
        guard self.account == account, job.clientRequestId == pending.id,
              job.kind == (isBook ? "book" : "local"),
              job.scopeKey == (isBook ? input["bookId"] as? String : conversation.scopeKey) else {
            throw ServerError.invalidResponse
        }
        return job
    }

    @MainActor
    func cachedAIThreads(content: ReadingContent) -> [InstanceAIThread]? {
        guard account != nil, let bookID = try? readingScope(content).book else { return nil }
        return aiThreadsCache.cachedValue(for: bookID)
    }

    @MainActor
    func cachedAIThread(_ id: String) -> InstanceAIThreadDetail? {
        account == nil ? nil : aiThreadDetailCache.cachedValue(for: id)
    }

    @MainActor
    func invalidateAIThreadCaches(for bookID: String? = nil, threadID: String? = nil, discard: Bool = false) {
        if let bookID { aiThreadsCache.invalidate(for: bookID, discard: discard) }
        else { aiThreadsCache.invalidateAll(discard: discard) }
        if let threadID { aiThreadDetailCache.invalidate(for: threadID, discard: discard) }
    }

    func aiThreads(content: ReadingContent, limit: Int = 50, force: Bool = false) async throws -> [InstanceAIThread] {
        let bookID = try readingScope(content).book
        guard let account else { throw ServerError.status(401) }
        let result = try await aiThreadsCache.read(for: bookID, force: force) {
            let fetched: [InstanceAIThread] = try await self.get(["ai", "threads"], query: [
                URLQueryItem(name: "bookId", value: bookID),
                URLQueryItem(name: "limit", value: String(min(max(limit, 1), 100))),
            ])
            guard self.account == account else { throw CancellationError() }
            return fetched
        }
        guard self.account == account, !Task.isCancelled else { throw CancellationError() }
        return result
    }

    func aiThread(_ id: String, force: Bool = false) async throws -> InstanceAIThreadDetail {
        guard let account else { throw ServerError.status(401) }
        let result = try await aiThreadDetailCache.read(for: id, force: force) {
            let fetched: InstanceAIThreadDetail = try await self.get(["ai", "threads", id])
            guard self.account == account else { throw CancellationError() }
            return fetched
        }
        guard self.account == account, !Task.isCancelled else { throw CancellationError() }
        return result
    }

    func updateAIThread(_ id: String, settings: InstanceAIConversationSettings, modelID: String? = nil, destinationID: String? = nil) async throws -> InstanceAIThread {
        var settingsPayload: [String: Any] = [
            "readingScope": settings.readingScope,
            "enabledTools": settings.enabledTools,
            "assistantModeId": settings.assistantModeId,
        ]
        if let modelID, !modelID.isEmpty { settingsPayload["modelId"] = modelID }
        if let destinationID, !destinationID.isEmpty { settingsPayload["destinationId"] = destinationID }
        let updated: InstanceAIThread = try await readingMutation("PATCH", ["ai", "threads", id], ["settings": settingsPayload])
        await MainActor.run {
            invalidateAIThreadCaches(threadID: id, discard: true)
        }
        return updated
    }

    func aiMessageRevisions(threadID: String, messageID: String) async throws -> [InstanceAIMessageRevision] {
        try await get(["ai", "threads", threadID, "messages", messageID, "revisions"])
    }

    func selectAIMessageRevision(threadID: String, messageID: String) async throws -> InstanceAIMessageRevision {
        try await readingMutation("POST", ["ai", "threads", threadID, "messages", messageID, "revisions", "select"], [:])
    }

    func aiJob(_ id: String) async throws -> InstanceAIJob { try await get(["ai", "jobs", id]) }

    func aiJobs(content: ReadingContent) async throws -> [InstanceAIJob] {
        let kind: String, scope: String
        switch content {
        case .server:
            kind = "book"
            scope = try readingScope(content).book
        case .device:
            kind = "local"
            scope = content.readerAIKey
        }
        return try await get(["ai", "jobs"], query: [URLQueryItem(name: "kind", value: kind), URLQueryItem(name: "scopeKey", value: scope)])
    }

    func cancelAIJob(_ id: String) async throws -> InstanceAIJob {
        try await readingMutation("POST", ["ai", "jobs", id, "cancel"], [:])
    }

    func acknowledgeAIJob(_ id: String) async throws {
        let _: String? = try await readingMutation("POST", ["ai", "jobs", id, "acknowledge"], [:])
    }

    enum ReaderServiceManagement {
        case aiConnections, aiModels, aiConnectionModels(String), aiPrompts, speechServices

        var route: [String] {
            switch self {
            case .aiConnections: ["ai", "connections"]
            case .aiModels: ["ai", "models"]
            case let .aiConnectionModels(id): ["ai", "connections", id, "models"]
            case .aiPrompts: ["ai", "prompts"]
            case .speechServices: ["tts", "services"]
            }
        }
    }

    func manageReaderService<Value: Decodable>(_ resource: ReaderServiceManagement, method: String,
                                                path: [String] = [], body: [String: Any] = [:]) async throws -> Value {
        guard let account else { throw ServerError.status(401) }
        let value: Value = try await readingMutation(method, resource.route + path, body)
        guard self.account == account else { throw ServerError.status(403) }
        switch resource {
        case .aiConnections, .aiModels, .aiConnectionModels, .aiPrompts:
            if method != "GET" { invalidateAIReads() }
        case .speechServices:
            if method != "GET" { invalidateSpeechReads() }
        }
        return value
    }

    private func readerServiceRequest(_ route: [String], body: [String: Any]) throws -> URLRequest {
        var request = try request(route)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: body)
        return request
    }
}

extension BookDockServer {
    enum AIModelKind: String { case chat, embedding }

    func aiThreads(bookID: String) async throws -> [InstanceAIThread] {
        try await interactionRead(["ai", "threads"], query: [URLQueryItem(name: "bookId", value: bookID)])
    }

    func updateAIThread(_ id: String, title: String) async throws -> InstanceAIThread {
        try await readingMutation("PATCH", ["ai", "threads", id], ["title": title])
    }

    func deleteAIThread(_ id: String) async throws {
        try await bookLifecycle("DELETE", ["ai", "threads", id])
        invalidateAIThreadCaches(threadID: id, discard: true)
    }

    func discoverAIConnectionModels(_ id: String, kind: AIModelKind? = nil) async throws -> [InstanceAIModel] {
        var fields: [String: Any] = [:]
        fields["kind"] = kind?.rawValue
        let models: [InstanceAIModel] = try await readingMutation("POST", ["ai", "connections", id, "models", "discover"], fields)
        invalidateAIReads()
        return models
    }

    func testAIModel(_ id: String) async throws -> InstanceAIModelTest {
        try await readingMutation("POST", ["ai", "models", id, "test"], [:])
    }

    func reorderAIPrompts(_ ids: [String]) async throws -> [ReaderAICommand] {
        try await readingMutation("PUT", ["ai", "prompts", "reorder"], ["ids": ids])
    }

    func testSpeechService(_ id: String) async throws -> Bool {
        let result: SpeechTest = try await readingMutation("POST", ["tts", "services", id, "test"], [:])
        return result.ok
    }

    func testSpeechServiceDraft(_ draft: InstanceSpeechServiceDraft) async throws -> Bool {
        let encoded = try JSONEncoder().encode(draft)
        guard let fields = try JSONSerialization.jsonObject(with: encoded) as? [String: Any] else {
            throw ReaderServiceError.invalidInput
        }
        let result: SpeechTest = try await readingMutation("POST", ["tts", "services", "test"], fields)
        return result.ok
    }

    func reorderSpeechServices(_ ids: [String]) async throws -> [InstanceSpeechService] {
        let updated: [InstanceSpeechService] = try await readingMutation("PUT", ["tts", "services", "order"], ["ids": ids])
        await MainActor.run { invalidateSpeechReads() }
        return updated
    }

    private struct SpeechTest: Decodable { let ok: Bool }
}

private extension KeyedDecodingContainer {
    func decodeRoundedInt(forKey key: Key) throws -> Int {
        if let value = try? decode(Int.self, forKey: key) {
            return value
        }
        let value = try decode(Double.self, forKey: key)
        guard let rounded = Int(exactly: value.rounded()) else {
            throw DecodingError.dataCorruptedError(forKey: key, in: self, debugDescription: "Number exceeds the integer range.")
        }
        return rounded
    }

    func decodeRoundedIntIfPresent(forKey key: Key) throws -> Int? {
        guard contains(key) else { return nil }
        if try decodeNil(forKey: key) { return nil }
        return try decodeRoundedInt(forKey: key)
    }
}
