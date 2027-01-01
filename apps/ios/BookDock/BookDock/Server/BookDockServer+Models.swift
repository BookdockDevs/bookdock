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
    var coverVersion: String? = nil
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
    var sourceUnavailable: Bool? = nil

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

nonisolated struct ServerShelf: Codable, Identifiable, Hashable {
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
    nonisolated init(from decoder: Decoder) throws {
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

nonisolated struct ServerCategory: Codable, Identifiable, Hashable {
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

nonisolated struct ServerTag: Codable, Identifiable, Hashable {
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

nonisolated enum LibrarySearchScope: String, CaseIterable, Hashable, Sendable {
    case basic
    case full
}

nonisolated struct BookQueryFilter: Equatable {
    var search: String = ""
    var searchScope: LibrarySearchScope = .basic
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


extension BookDockServer {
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
}
