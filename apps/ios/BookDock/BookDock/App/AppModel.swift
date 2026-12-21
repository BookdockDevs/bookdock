import Foundation
import Observation
import SwiftUI

enum LibrarySourceFilter: String, CaseIterable, Identifiable {
    case all
    case device
    case server
    case downloaded

    var id: String { rawValue }

    var label: String {
        switch self {
        case .all: return bookDockText("全部来源")
        case .device: return bookDockText("本机")
        case .server: return bookDockText("服务器")
        case .downloaded: return bookDockText("已离线")
        }
    }
}

enum LibraryViewMode: String, CaseIterable {
    case grid2
    case grid3
    case list

    var isGrid: Bool { self != .list }
}

struct ToastMessage: Identifiable, Equatable {
    enum Style {
        case success, info, warning, error
    }

    let id = UUID()
    let style: Style
    let text: String
}

enum LibraryBookItem: Identifiable, Hashable {
    case device(DeviceBook, readStatus: ReaderReadStatus)
    case server(ServerBook, downloaded: Bool)

    var id: String {
        switch self {
        case .device(let book, _): return "device:\(book.id.uuidString)"
        case .server(let book, _): return "server:\(book.id)"
        }
    }

    var title: String {
        switch self {
        case .device(let book, _): return book.title
        case .server(let book, _): return book.title
        }
    }

    var author: String? {
        switch self {
        case .device(let book, _): return book.authors?.first
        case .server(let book, _):
            let trimmed = book.author?.trimmingCharacters(in: .whitespacesAndNewlines)
            return (trimmed?.isEmpty == false) ? trimmed : nil
        }
    }

    var format: String {
        switch self {
        case .device(let book, _): return book.format
        case .server(let book, _): return book.format
        }
    }

    var isDevice: Bool {
        if case .device = self { return true }
        return false
    }

    var isDownloaded: Bool {
        if case .server(_, let downloaded) = self { return downloaded }
        return false
    }

    var serverBook: ServerBook? {
        if case .server(let book, _) = self { return book }
        return nil
    }

    var deviceBook: DeviceBook? {
        if case .device(let book, _) = self { return book }
        return nil
    }

    var readStatus: ReaderReadStatus? {
        switch self {
        case .device(_, let readStatus): return readStatus
        case .server(let book, _): return book.readStatus
        }
    }

    var progress: Double? {
        switch self {
        case .device(let book, _): return book.readFraction.map { $0 * 100 }
        case .server(let book, _): return book.progress
        }
    }

    var progressPercent: Int? {
        guard let progress, progress.isFinite, progress >= 0.5 else { return nil }
        return Int(min(100, progress).rounded())
    }

    var lastReadAt: Int? {
        switch self {
        case .device(let book, _): return book.lastReadAt
        case .server(let book, _): return book.lastReadAt
        }
    }

    var createdAt: Int? {
        switch self {
        case .device(let book, _): return book.createdAt
        case .server(let book, _): return book.createdAt
        }
    }

    var size: Int? {
        switch self {
        case .device(let book, _): return book.size
        case .server(let book, _): return book.size
        }
    }

    var deletedAt: Int? { deviceBook?.deletedAt ?? serverBook?.deletedAt }

    var paletteSeed: String {
        switch self {
        case .device(let book, _): return book.id.uuidString
        case .server(let book, _): return book.coverPaletteKey ?? book.id
        }
    }

    var isPinned: Bool {
        switch self {
        case .device(let book, _): return book.pinned == true
        case .server(let book, _): return book.pinnedAt != nil
        }
    }

    var isHidden: Bool {
        switch self {
        case .device(let book, _): return book.hidden == true
        case .server(let book, _): return book.hidden == true
        }
    }

    var allAuthors: [String] {
        switch self {
        case .device(let book, _): return book.authors ?? []
        case .server(let book, _): return book.authors ?? (author.map { [$0] } ?? [])
        }
    }

    var seriesName: String? {
        switch self {
        case .device(let book, _): return book.effectiveMetadata.series
        case .server(let book, _): return book.sharedMetadata?.series ?? book.meta?.bookmeta?.series
        }
    }

    var customPaletteId: String? {
        switch self {
        case .device(let book, _): return book.coverPaletteId
        case .server(let book, _): return book.coverPaletteId
        }
    }

    var coverBookID: String? {
        if case .server(let book, _) = self, book.coverKey != nil { return book.id }
        return nil
    }

    func hash(into hasher: inout Hasher) {
        hasher.combine(id)
    }

    static func == (lhs: LibraryBookItem, rhs: LibraryBookItem) -> Bool {
        switch (lhs, rhs) {
        case (.device(let a, let sa), .device(let b, let sb)):
            return a.id == b.id && a.title == b.title && a.authors == b.authors && a.format == b.format &&
                a.editedMetadata == b.editedMetadata && a.readFraction == b.readFraction && a.lastReadAt == b.lastReadAt && sa == sb
        case (.server(let a, let da), .server(let b, let db)):
            return a == b && da == db
        default:
            return false
        }
    }
}

struct ArchiveBookEntry: Identifiable, Hashable {
    let id: String
    let title: String
    let author: String?
    let format: String
    let readStatus: ReaderReadStatus?
    let progress: Double?
    var durationSeconds: Int
    var readingDays: Int?
    var highlights: Int
    var ideas: Int
    var bookmarks: Int
    let lastActivityAt: Int?
    let isDevice: Bool
    let isImported: Bool
    let isCatalogRemoved: Bool
    let deviceBookID: UUID?
    let serverBookID: String?
    let coverKey: String?
    let paletteSeed: String
    let customPaletteId: String?
    var reviews: Int = 0

    var firstRecordAt: Int? = nil
    var lastRecordAt: Int? = nil
    var referenceDurationSeconds: Int = 0

    var coverURL: URL? = nil
    var missingTitle = false

    var rankedDuration: Int { durationSeconds + referenceDurationSeconds }
    var totalNotes: Int { highlights + ideas + bookmarks + reviews }
    var isOpenable: Bool { !isImported && !isCatalogRemoved }

    var previewLibraryItem: LibraryBookItem {
        if let deviceBookID {
            return .device(
                DeviceBook(
                    id: deviceBookID,
                    title: title,
                    fileName: "",
                    format: format,
                    authors: author.map { [$0] }
                ),
                readStatus: readStatus ?? .idle
            )
        }
        return .server(
            ServerBook(
                id: serverBookID ?? id,
                title: title,
                format: format,
                revisionId: nil,
                size: nil,
                readStatus: readStatus,
                author: author,
                coverKey: coverKey,
                coverPaletteId: customPaletteId,
                coverPaletteKey: paletteSeed,
                progress: progress
            ),
            downloaded: false
        )
    }
}

struct ArchiveMarkItem: Identifiable, Hashable {
    let id: String
    let type: ReaderMarkType
    let text: String
    let note: String?
    let chapter: String?
    let color: String
    let createdAt: Int?
    var style: String = "highlight"
    var cfiRange: String? = nil
    var cfiAnchor: String? = nil
    var revisionID: String? = nil
    var locationAvailable: Bool? = nil
    var images: [ReaderContentImage]? = nil
    var contextText: String? = nil
    var chapterHref: String? = nil
    var importChapterIndex: Int? = nil
    var importLocator: String? = nil
    var visibility: ReaderVisibility? = nil

    var bookmarkText: BookmarkText { BookmarkText(text: text, contextText: contextText, chapter: chapter) }

    init(
        id: String,
        type: ReaderMarkType,
        text: String,
        note: String?,
        chapter: String?,
        color: String,
        createdAt: Int?,
        style: String = "highlight",
        cfiRange: String? = nil,
        cfiAnchor: String? = nil,
        revisionID: String? = nil,
        locationAvailable: Bool? = nil,
        images: [ReaderContentImage]? = nil,
        contextText: String? = nil,
        chapterHref: String? = nil,
        importChapterIndex: Int? = nil,
        importLocator: String? = nil,
        visibility: ReaderVisibility? = nil
    ) {
        self.id = id
        self.type = type
        self.text = text
        self.note = note
        self.chapter = chapter
        self.color = color
        self.createdAt = createdAt
        self.style = style
        self.cfiRange = cfiRange
        self.cfiAnchor = cfiAnchor
        self.revisionID = revisionID
        self.locationAvailable = locationAvailable
        self.images = images
        self.contextText = contextText
        self.chapterHref = chapterHref
        self.importChapterIndex = importChapterIndex
        self.importLocator = importLocator
        self.visibility = visibility
    }

    init(from mark: ReaderMark) {
        self.init(
            id: mark.id,
            type: mark.type,
            text: mark.text,
            note: mark.note,
            chapter: mark.chapter,
            color: mark.color,
            createdAt: mark.createdAt ?? mark.updatedAt,
            style: mark.style,
            cfiRange: mark.cfiRange,
            cfiAnchor: mark.cfiAnchor,
            revisionID: mark.revisionId,
            locationAvailable: mark.locationAvailable,
            images: mark.images,
            contextText: mark.contextText,
            chapterHref: mark.chapterHref,
            importChapterIndex: mark.importChapterIndex,
            visibility: mark.visibility
        )
    }

    var asReaderMark: ReaderMark {
        ReaderMark(
            id: id,
            type: type,
            cfiRange: cfiRange,
            cfiAnchor: cfiAnchor,
            text: text,
            note: note,
            chapter: chapter,
            style: style,
            color: color,
            revisionId: revisionID,
            locationAvailable: locationAvailable,
            createdAt: createdAt,
            updatedAt: createdAt,
            visibility: visibility,
            images: images,
            contextText: contextText,
            chapterHref: chapterHref,
            importChapterIndex: importChapterIndex
        )
    }

    func navigation(in revision: String) -> String? {
        guard locationAvailable != false, revisionID == nil || revisionID == revision else { return nil }
        return [cfiRange, cfiAnchor].compactMap { $0 }.first { $0.hasPrefix("epubcfi(") }
    }

    /// Fallback for locally archived marks that only carry chapter metadata or
    /// whose CFI is absent: resolve the reader section href from the local TOC.
    func chapterAnchor(in chapters: [ArchiveChapter]) -> String? {
        guard !chapters.isEmpty else { return nil }
        let rawHref = chapterHref?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if !rawHref.isEmpty {
            let base = rawHref.split(separator: "#", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? rawHref
            if let matched = chapters.first(where: { ($0.href ?? "").trimmingCharacters(in: .whitespacesAndNewlines) == base }) {
                if rawHref.contains("#"), rawHref.hasPrefix(base) { return rawHref }
                return matched.href ?? rawHref
            }
        }
        let title = chapter?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if !title.isEmpty,
           let matched = chapters.first(where: { $0.title.trimmingCharacters(in: .whitespacesAndNewlines) == title }),
           let href = matched.href?.trimmingCharacters(in: .whitespacesAndNewlines), !href.isEmpty {
            return href
        }
        return nil
    }
}

struct ArchiveCompletionItem: Identifiable, Hashable {
    let id: String
    let completedAt: Int
    let createdAt: Int
}

struct ArchiveBookDetailData {
    let marks: [ArchiveMarkItem]
    let sessions: [ReaderTime]
    let totalSeconds: Int
    let readingDays: Int
    var daily: [BookDockServer.ReadingDailyItem] = []
    var hourly: [BookDockServer.ReadingHourlyItem] = []
    var completions: [ArchiveCompletionItem] = []
    var sourceAvailable: Bool = true
    var nextSessionCursor: String? = nil
    var remainingSeconds: Int? = nil
    var totalWordsRead: Int? = nil
    var wordState: String? = nil
    var referenceDurationSeconds = 0
    var earliestDate: String? = nil
    var deviceReview: DeviceBookReview? = nil
    var instanceReviews: [InstanceReview] = []
}

struct ArchiveStatsSnapshot: Codable {
    let summary: BookDockServer.ReadingSummary?
    let daily: [BookDockServer.ReadingDailyItem]
    let yearlyDaily: [BookDockServer.ReadingDailyItem]
    let hourly: [BookDockServer.ReadingHourlyItem]
    let byBook: [BookDockServer.ReadingBookStatItem]
    let byCategory: [BookDockServer.ReadingCategoryStatItem]
    let byTag: [BookDockServer.ReadingTagStatItem]
}

@MainActor
@Observable
final class AppModel {
    struct CorrespondingUpload: Identifiable {
        let id = UUID()
        let connection: BookDockServer
        let file: URL
        let title: String
    }

    private static let viewModeKey = "bookdock.library.viewMode"
    private static let sortByKey = "bookdock.library.sortBy"
    private static let sortOrderKey = "bookdock.library.sortOrder"
    private static let sourceFilterKey = "bookdock.library.sourceFilter"
    private static let showsHiddenBooksKey = "bookdock.library.showsHiddenBooks"
    private static let searchHistoryKey = "bookdock.library.searchHistory"

    private(set) var server: BookDockServer?
    private(set) var remoteStore: RemoteReadingStore?
    private(set) var deviceBooks: [DeviceBook] = []
    private(set) var deviceReadStatuses: [UUID: ReaderReadStatus] = [:]
    var appPreferences = AppPreferences.load() { didSet { appPreferences.save() } }
    private(set) var localProfile = LocalProfile.load()
    private(set) var localAvatarImage: UIImage? = LocalProfile.loadAvatarImage()
    private(set) var deviceTimerExpiry: Int?
    private(set) var serverPreferences: BookDockServer.Preferences? {
        didSet {
            if let key = serverSettingsKey, let serverPreferences, let data = try? JSONEncoder().encode(serverPreferences) {
                UserDefaults.standard.set(data, forKey: key)
            }
        }
    }
    private(set) var activeAccount: BookDockServer.Account? {
        didSet {
            if let key = accountProfileCacheKey, let activeAccount, let data = try? JSONEncoder().encode(activeAccount) {
                UserDefaults.standard.set(data, forKey: key)
            }
        }
    }
    var unreadNotificationCount = 0
    private(set) var instance: BookDockServer.Instance?
    private(set) var instanceVersion: String?
    private(set) var serverRecentBooks: [ServerBook] = []
    private(set) var readingSummary: BookDockServer.ReadingSummary?
    private var serverReadingSummary: BookDockServer.ReadingSummary?
    private(set) var serverArchiveBooks: [BookDockServer.ServerArchiveBook] = []
    private(set) var deviceArchiveEntries: [ArchiveBookEntry] = []
    private(set) var recentDailyReading: [BookDockServer.ReadingDailyItem] = []
    private var archiveDailyWeek: String?
    private var archiveRemoteDaily: [BookDockServer.ReadingDailyItem] = []
    private var archiveRefreshID: UUID?
    private(set) var archiveRefreshing = false
    private(set) var archiveHasSnapshot = false
    private(set) var archiveOfflineFallback = false
    private(set) var archiveRevision = 0
    private let archiveStatsCache = KeyedSessionCache<String, ArchiveStatsSnapshot>(maxAge: .seconds(60), limit: 12)
    private let archiveBookDetailCache = KeyedSessionCache<String, ArchiveBookDetailData>(maxAge: .seconds(60), limit: 24)
    private let archiveChaptersCache = KeyedSessionCache<String, [ArchiveChapter]>(maxAge: .seconds(300), limit: 24)
    private(set) var recentlyDeleted: [LibraryBookItem] = []
    private(set) var incomingBooks: [IncomingBookImport] = []
    var pendingImport: IncomingBookImport? {
        guard !busy, alertMessage == nil, correspondingUpload == nil else { return nil }
        return incomingBooks.first
    }
    private(set) var serverBooks: [ServerBook] = []
    private(set) var downloadedBooks: [ServerBook] = []
    private(set) var cachedServerBooks: [RemoteReadingStore.CachedBook] = []
    private(set) var privateLibrary: ServerLibrary?
    private(set) var sharedLibraries: [ServerLibrary] = []
    private(set) var shelves: [ServerShelf] = []
    private(set) var categories: [ServerCategory] = []
    private(set) var tags: [ServerTag] = []
    private var visiblePrivateCategories: [ServerCategory] = []
    private var visiblePrivateTags: [ServerTag] = []
    private let deviceCatalog = DeviceCatalogStore()
    private(set) var deviceCatalogSnapshot = DeviceCatalogStore.Snapshot()
    private var deviceTaxonomy = DeviceCatalogStore.Projection()
    private(set) var searchHistory: [String] = []

    var activeLibrary: ServerLibrary?
    var viewingRecentlyDeleted: Bool = false
    var selectedShelf: ServerShelf?
    var selectedCategory: ServerCategory? {
        didSet {
            if oldValue?.path != selectedCategory?.path { categoryDirectOnly = false }
        }
    }
    var categoryDirectOnly = false

    var canSwitchCategoryScope: Bool {
        guard activeLibrary != nil, let path = selectedCategory?.path, path.count == 1 else { return false }
        return directoryCategories.contains { $0.path.count > path.count && $0.path.starts(with: path) }
    }
    var selectedTag: ServerTag?
    var sourceFilter: LibrarySourceFilter {
        didSet { UserDefaults.standard.set(sourceFilter.rawValue, forKey: Self.sourceFilterKey) }
    }
    var formatFilter: String? = nil
    var authorFilter: String? = nil
    var seriesFilter: String? = nil
    var showsHiddenBooks: Bool {
        didSet { UserDefaults.standard.set(showsHiddenBooks, forKey: Self.showsHiddenBooksKey) }
    }
    var readStatusFilter: ReaderReadStatus? = nil
    var sortBy: BookSortField {
        didSet { UserDefaults.standard.set(sortBy.rawValue, forKey: Self.sortByKey) }
    }
    var sortOrder: BookSortOrder {
        didSet { UserDefaults.standard.set(sortOrder.rawValue, forKey: Self.sortOrderKey) }
    }
    var searchText: String = ""

    var viewMode: LibraryViewMode {
        didSet { UserDefaults.standard.set(viewMode.rawValue, forKey: Self.viewModeKey) }
    }

    var publication: ReadingPublication?
    var temporaryDirectory: URL?
    var correspondingUpload: CorrespondingUpload?
    var toast: ToastMessage?
    var alertMessage: String?
    var busy = false
    var refreshing = false
    private(set) var isRestoringSession = false

    private var toastTask: Task<Void, Never>?
    private var catalogRequest: UUID?
    private var filterTask: Task<Void, Never>?
    private var loginRefreshTask: Task<Void, Never>?
    private var readerPrefetchTask: Task<Void, Never>?
    private var readerOpenTask: Task<Void, Never>?
    private(set) var openingBookTitle: String?
    private enum ServerBookListing: Equatable {
        case none
        case mirror
        case paginated(BookQueryFilter)
    }

    private var serverBookListing: ServerBookListing = .none
    private var loadedDirectoryID: String?

    init() {
        let raw = UserDefaults.standard.string(forKey: Self.viewModeKey)
        if raw == "grid" {
            self.viewMode = .grid2
        } else {
            self.viewMode = LibraryViewMode(rawValue: raw ?? "") ?? .grid2
        }
        self.sourceFilter = LibrarySourceFilter(rawValue: UserDefaults.standard.string(forKey: Self.sourceFilterKey) ?? "") ?? .all
        self.showsHiddenBooks = UserDefaults.standard.bool(forKey: Self.showsHiddenBooksKey)
        self.sortBy = BookSortField(rawValue: UserDefaults.standard.string(forKey: Self.sortByKey) ?? "") ?? .lastReadAt
        self.sortOrder = BookSortOrder(rawValue: UserDefaults.standard.string(forKey: Self.sortOrderKey) ?? "") ?? .desc
        self.searchHistory = UserDefaults.standard.stringArray(forKey: Self.searchHistoryKey) ?? []
    }

    func recordSearch(_ rawQuery: String) {
        let trimmed = rawQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        searchHistory.removeAll { $0.caseInsensitiveCompare(trimmed) == .orderedSame }
        searchHistory.insert(trimmed, at: 0)
        if searchHistory.count > 8 {
            searchHistory = Array(searchHistory.prefix(8))
        }
        UserDefaults.standard.set(searchHistory, forKey: Self.searchHistoryKey)
    }

    func removeSearchHistoryItem(_ term: String) {
        searchHistory.removeAll { $0 == term }
        UserDefaults.standard.set(searchHistory, forKey: Self.searchHistoryKey)
    }

    func clearSearchHistory() {
        searchHistory = []
        UserDefaults.standard.removeObject(forKey: Self.searchHistoryKey)
    }

    var isConnected: Bool { server != nil }

    var hasServerContext: Bool { isConnected || !serverBooks.isEmpty }

    var personalLibraryTitle: String {
        let name = isConnected ? privateLibrary?.name : appPreferences.personalLibraryName
        return (name?.isEmpty == false ? name : nil) ?? bookDockText("个人书库")
    }

    var canRenamePersonalLibrary: Bool {
        !isRestoringSession && (server == nil || privateLibrary != nil)
    }

    var activeLibraryTitle: String {
        if viewingRecentlyDeleted { return bookDockText("最近删除") }
        return activeLibrary?.name ?? personalLibraryTitle
    }

    func renamePersonalLibrary(to name: String, using connection: BookDockServer?) async throws {
        guard server === connection else { throw CancellationError() }
        guard let connection else {
            appPreferences.personalLibraryName = name
            return
        }
        guard let account = connection.account, let libraryID = privateLibrary?.id else {
            throw ServerError.status(401)
        }
        let renamed = try await connection.renamePrivateLibrary(libraryID, name: name)
        guard server === connection, connection.account == account,
              var current = privateLibrary, current.id == libraryID else { throw CancellationError() }
        guard renamed.id == libraryID, renamed.type == "private" else { throw ServerError.invalidResponse }
        guard (current.updatedAt ?? 0) <= (renamed.updatedAt ?? 0) else { return }
        current.name = renamed.name
        current.updatedAt = renamed.updatedAt
        privateLibrary = current
        cacheLibraries(for: account)
    }

    var buildInformation: AppBuildInformation { AppBuildInformation(instanceVersion: instanceVersion) }

    var allowsServerUpload: Bool {
        guard server != nil else { return false }
        return activeAccount?.role == "owner" || server?.accountInfo?.role == "owner" || instance?.allowUserUpload != false
    }

    var defaultImportDestination: BookImportDestination {
        allowsServerUpload ? appPreferences.defaultImportDestination : .device
    }

    var availableImportDestinations: [BookImportDestination] {
        guard allowsServerUpload else { return [.device] }
        return defaultImportDestination == .server ? [.server, .device] : [.device, .server]
    }

    var libraryImportDestination: BookImportDestination? {
        switch sourceFilter {
        case .device: .device
        case .server: .server
        case .all, .downloaded: nil
        }
    }

    var normalizeTitle: Bool {
        server == nil ? appPreferences.normalizeTitle : serverPreferences?.library?.normalizeTitle != false
    }

    private var serverSettingsKey: String? {
        server?.account.map { "bookdock.server.preferences." + ReadingContent.hash([$0.instance.absoluteString, $0.id]) }
    }

    private var accountProfileCacheKey: String? {
        server?.account.map { "bookdock.account.profile." + ReadingContent.hash([$0.instance.absoluteString, $0.id]) }
    }

    var recentBooks: [LibraryBookItem] {
        let device = deviceBooks.filter { deviceTaxonomy.visibleIDs.contains($0.id.uuidString) }
            .map { LibraryBookItem.device($0, readStatus: deviceReadStatuses[$0.id] ?? .idle) }
        let cached = Dictionary(downloadedBooks.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        let localProgress = Dictionary((downloadedBooks + cachedServerBooks.map(\.book)).map { ($0.id, $0) },
                                       uniquingKeysWith: { first, _ in first })
        let online = Set(serverRecentBooks.map(\.id))
        let onlineRows = serverRecentBooks.map { mergingDownloadProgress(into: $0, from: localProgress[$0.id]) }
        let locallyRead = cachedServerBooks.map(\.book).filter { !online.contains($0.id) && cached[$0.id] == nil }
        let remote = (onlineRows + downloadedBooks.filter { !online.contains($0.id) } + locallyRead)
            .map { LibraryBookItem.server($0, downloaded: cached[$0.id] != nil) }
        return Array((device + remote).filter { $0.progress != nil && $0.readStatus == .reading }
            .sorted { ($0.lastReadAt ?? 0, $0.id) > ($1.lastReadAt ?? 0, $1.id) }.prefix(8))
    }

    private func mergingDownloadProgress(into book: ServerBook, from offline: ServerBook?) -> ServerBook {
        guard let offline, offline.revisionId == book.revisionId,
              (offline.lastReadAt ?? 0) > (book.lastReadAt ?? 0) else { return book }
        var updated = book
        updated.lastReadAt = offline.lastReadAt
        updated.progress = offline.progress ?? book.progress
        updated.readStatus = offline.readStatus ?? book.readStatus
        return updated
    }

    func setNormalizeTitle(_ enabled: Bool) async throws {
        guard let connection = server else { appPreferences.normalizeTitle = enabled; return }
        guard let account = connection.account else { throw ServerError.status(401) }
        let result = try await connection.setNormalizeTitle(enabled)
        if server === connection, connection.account == account { serverPreferences = result }
    }

    var trashAutoCleanDays: Int {
        server == nil ? appPreferences.trashAutoCleanDays : serverPreferences?.trash?.autoCleanDays ?? 30
    }

    var instanceTrashCapacity: Int? {
        guard server != nil, serverPreferences?.trash?.enabled != false,
              let cap = serverPreferences?.trash?.maxTrashBytes, cap > 0 else { return nil }
        return cap
    }

    func trashDeadline(for item: LibraryBookItem) -> Int? {
        if let device = item.deviceBook { return device.trashExpiresAt }
        guard let deletedAt = item.deletedAt, trashAutoCleanDays > 0 else { return nil }
        return deletedAt + trashAutoCleanDays * 86_400_000
    }

    func setTrashAutoCleanDays(_ days: Int) async throws {
        guard let connection = server else { appPreferences.trashAutoCleanDays = days; return }
        guard let account = connection.account else { throw ServerError.status(401) }
        let result = try await connection.setTrashAutoCleanDays(days)
        if server === connection, connection.account == account { serverPreferences = result }
    }

    private var usesDeviceDirectory: Bool { activeLibrary == nil && (server == nil || sourceFilter == .all || sourceFilter == .device) }

    private var usesServerDirectory: Bool { activeLibrary != nil || (server != nil && sourceFilter != .device) }

    var directoryShelves: [ServerShelf] {
        directoryShelves(device: deviceTaxonomy, includeHidden: showsHiddenBooks)
    }

    private func directoryShelves(device: DeviceCatalogStore.Projection, includeHidden: Bool) -> [ServerShelf] {
        let local = device.shelves.filter { $0.id.hasPrefix("device:") }
        let deviceCounts = Dictionary(uniqueKeysWithValues: device.shelves.map { ($0.id, $0.bookCount) })
        let accountShelves = shelves.filter { includeHidden || !$0.hidden }.map { shelf in
            var combined = shelf
            let count = accountShelfKey(shelf.id).flatMap { deviceCounts[$0] } ?? 0
            combined.bookCount = (usesServerDirectory ? shelf.bookCount : 0) + (usesDeviceDirectory ? count : 0)
            return combined
        }
        return sortedDirectory((usesServerDirectory || usesDeviceDirectory ? accountShelves : []) + (usesDeviceDirectory ? local : []), kind: .shelf)
    }

    private func accountShelfKey(_ shelfID: String) -> String? {
        guard let account = server?.account else { return nil }
        return "account:" + ReadingContent.hash([account.instance.absoluteString, account.id, shelfID])
    }

    private var accountCatalogShelves: [DeviceCatalogOrganization.Shelf] {
        shelves.enumerated().compactMap { index, shelf in
            guard let id = accountShelfKey(shelf.id) else { return nil }
            return DeviceCatalogOrganization.Shelf(id: id, name: shelf.name, pinned: shelf.pinned,
                hidden: shelf.hidden, sortOrder: index, createdAt: 0, updatedAt: 0)
        }
    }

    var deviceMembershipShelves: [ServerShelf] { deviceTaxonomy.shelves }

    var directoryCategories: [ServerCategory] {
        directoryCategories(device: deviceTaxonomy, includeHidden: showsHiddenBooks)
    }

    private func directoryCategories(device: DeviceCatalogStore.Projection, includeHidden: Bool) -> [ServerCategory] {
        let visible = activeLibrary == nil ? visiblePrivateCategories : categories.filter { !$0.hidden }
        let remote = usesServerDirectory ? (includeHidden ? categories : visible) : []
        let localRows = usesDeviceDirectory ? device.categories : []
        let local = Dictionary(uniqueKeysWithValues: localRows.map { (Data($0.id.utf8), $0) })
        let remotePaths = Set(remote.map { Data($0.id.utf8) })
        let merged = remote.map { item in
            guard let device = local[Data(item.id.utf8)] else { return item }
            var combined = item
            combined.bookCount += device.bookCount
            combined.subtreeBookCount += device.subtreeBookCount
            return combined
        } + localRows.filter { !remotePaths.contains(Data($0.id.utf8)) }
        let sorted = sortedDirectory(merged, kind: .category)
        let children = Dictionary(grouping: sorted.filter { $0.path.count == 2 }, by: { Data($0.path[0].utf8) })
        return sorted.filter { $0.path.count == 1 }.flatMap { [$0] + (children[Data($0.path[0].utf8)] ?? []) }
    }

    var directoryTags: [ServerTag] {
        directoryTags(device: deviceTaxonomy, includeHidden: showsHiddenBooks)
    }

    var hasManageableDirectoryTags: Bool {
        canManageClassification && ((usesServerDirectory && !tags.isEmpty) ||
            (usesDeviceDirectory && deviceBooks.contains {
                deviceCatalogSnapshot.membership[$0.id.uuidString]?.tags.isEmpty == false
            }))
    }

    private func directoryTags(device: DeviceCatalogStore.Projection, includeHidden: Bool) -> [ServerTag] {
        let visible = activeLibrary == nil ? visiblePrivateTags : tags.filter { !$0.hidden }
        let remote = usesServerDirectory ? (includeHidden ? tags : visible) : []
        guard usesDeviceDirectory else { return sortedDirectory(remote, kind: .tag) }
        let local = Dictionary(uniqueKeysWithValues: device.tags.map { (Data($0.name.utf8), $0) })
        let remoteNames = Set(remote.map { Data($0.name.utf8) })
        let merged = remote.map { item in
            guard let device = local[Data(item.name.utf8)] else { return item }
            var combined = item
            combined.bookCount += device.bookCount
            return combined
        } + device.tags.filter { !remoteNames.contains(Data($0.name.utf8)) }
        return sortedDirectory(merged, kind: .tag)
    }

    var personalLibraryCount: Int {
        let deviceCount = deviceBooks.filter { deviceTaxonomy.visibleIDs.contains($0.id.uuidString) }.count
        if activeLibrary == nil {
            let serverCount = serverBooks.filter { showsHiddenBooks || !isServerBookHidden($0) }.count
            return deviceCount + serverCount
        }
        return deviceCount + (privateLibrary?.workCount ?? 0)
    }

    var uncategorizedCount: Int {
        let serverUncategorized = serverBooks.filter {
            (showsHiddenBooks || !isServerBookHidden($0)) && ($0.categoryPath?.isEmpty != false)
        }.count
        if activeLibrary == nil {
            let deviceUncategorized = deviceBooks.filter {
                deviceTaxonomy.visibleIDs.contains($0.id.uuidString)
                    && (deviceCatalogSnapshot.membership[$0.id.uuidString]?.categoryPath?.isEmpty != false)
            }.count
            return deviceUncategorized + serverUncategorized
        }
        return serverUncategorized
    }

    var recentlyDeletedCount: Int {
        recentlyDeleted.count
    }

    private struct HiddenServerLookup {
        let hiddenShelfIDs: Set<String>
        let hiddenCategoryPaths: [[Data]]
        let hiddenTagNames: Set<Data>
        let fallbackToEffectiveHidden: Bool

        func isHidden(_ book: ServerBook) -> Bool {
            if book.hidden == true { return true }
            if book.sharedLibraryId == nil, let shelfID = book.shelfId, hiddenShelfIDs.contains(shelfID) {
                return true
            }
            if !hiddenCategoryPaths.isEmpty, let rawPath = book.categoryPath, !rawPath.isEmpty {
                let bookPath = rawPath.map { Data($0.utf8) }
                if hiddenCategoryPaths.contains(where: { bookPath.starts(with: $0) }) {
                    return true
                }
            }
            if !hiddenTagNames.isEmpty, let bookTags = book.tags, !bookTags.isEmpty {
                if bookTags.contains(where: { hiddenTagNames.contains(Data($0.utf8)) }) {
                    return true
                }
            }
            return fallbackToEffectiveHidden && book.effectiveHidden == true
        }
    }

    private func makeHiddenServerLookup() -> HiddenServerLookup {
        let directoryID = activeLibrary?.id ?? privateLibrary?.id
        return HiddenServerLookup(
            hiddenShelfIDs: Set(shelves.lazy.filter(\.hidden).map(\.id)),
            hiddenCategoryPaths: categories.compactMap { $0.hidden && !$0.path.isEmpty ? $0.path.map { Data($0.utf8) } : nil },
            hiddenTagNames: Set(tags.lazy.filter(\.hidden).map { Data($0.name.utf8) }),
            fallbackToEffectiveHidden: directoryID == nil || loadedDirectoryID != directoryID
        )
    }

    func isServerBookHidden(_ book: ServerBook) -> Bool {
        makeHiddenServerLookup().isHidden(book)
    }

    func directorySort(_ kind: DirectoryKind) -> DirectorySortPreference {
        appPreferences.directorySort[kind] ?? DirectorySortPreference(mode: .manual)
    }

    func setDirectorySort(_ choice: DirectorySortPreference, kind: DirectoryKind) {
        appPreferences.directorySort[kind] = choice
    }

    func isDirectoryModuleEnabled(_ kind: DirectoryKind) -> Bool {
        return appPreferences.directoryModules.contains(kind)
    }

    var enabledDirectoryModules: [DirectoryKind] {
        DirectoryKind.allCases.filter { isDirectoryModuleEnabled($0) }
    }

    func setDirectoryModule(_ kind: DirectoryKind, enabled: Bool) {
        if enabled {
            appPreferences.directoryModules.insert(kind)
        } else if appPreferences.directoryModules.count > 1 {
            appPreferences.directoryModules.remove(kind)
        }
    }

    private func sortedDirectory<Item: DirectoryEntry>(_ items: [Item], kind: DirectoryKind) -> [Item] {
        let input = items.map { DeviceCatalogStore.Sortable(id: $0.id, name: $0.name,
            bookCount: $0.bookCount, createdAt: $0.createdAt ?? 0, updatedAt: $0.updatedAt ?? 0, pinned: $0.pinned) }
        guard let ids = try? deviceCatalog.order(input, preference: directorySort(kind)) else { return items }
        let rows = Dictionary(items.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        return ids.compactMap { rows[$0] }
    }

    var availableAuthors: [String] {
        var seen = Set<String>()
        var result: [String] = []
        let appendName: (String) -> Void = { raw in
            let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !trimmed.isEmpty else { return }
            let key = trimmed.lowercased()
            if seen.insert(key).inserted {
                result.append(trimmed)
            }
        }
        if activeLibrary == nil {
            for book in deviceBooks where showsHiddenBooks || book.hidden != true {
                for name in book.authors ?? [] { appendName(name) }
            }
        }
        for book in serverBooks where showsHiddenBooks || !isServerBookHidden(book) {
            if let authors = book.authors, !authors.isEmpty {
                for name in authors { appendName(name) }
            } else if let author = book.author {
                appendName(author)
            }
        }
        return result.sorted { $0.localizedStandardCompare($1) == .orderedAscending }
    }

    var availableSeries: [String] {
        var seen = Set<String>()
        var result: [String] = []
        let appendSeries: (String?) -> Void = { raw in
            guard let trimmed = raw?.trimmingCharacters(in: .whitespacesAndNewlines), !trimmed.isEmpty else { return }
            let key = trimmed.lowercased()
            if seen.insert(key).inserted {
                result.append(trimmed)
            }
        }
        if activeLibrary == nil {
            for book in deviceBooks where showsHiddenBooks || book.hidden != true {
                appendSeries(book.effectiveMetadata.series)
            }
        }
        for book in serverBooks where showsHiddenBooks || !isServerBookHidden(book) {
            appendSeries(book.sharedMetadata?.series ?? book.meta?.bookmeta?.series)
        }
        return result.sorted { $0.localizedStandardCompare($1) == .orderedAscending }
    }

    var hasActiveFilters: Bool {
        activeLibrary != nil
            || selectedShelf != nil
            || selectedCategory != nil
            || selectedTag != nil
            || sourceFilter != .all
            || formatFilter != nil
            || authorFilter != nil
            || seriesFilter != nil
            || (!viewingRecentlyDeleted && readStatusFilter != nil)
            || !searchText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    var currentQueryFilter: BookQueryFilter {
        BookQueryFilter(
            search: searchText,
            sortBy: sortBy,
            sortOrder: sortOrder,
            shelfId: activeLibrary == nil && selectedShelf?.id.hasPrefix("device:") != true ? selectedShelf?.id : nil,
            categoryPath: selectedCategory?.path,
            categoryDirectOnly: canSwitchCategoryScope && categoryDirectOnly,
            tag: selectedTag?.name,
            format: formatFilter,
            readStatus: activeLibrary == nil ? readStatusFilter : nil,
            author: authorFilter, series: seriesFilter, showHidden: showsHiddenBooks
        )
    }

    var visibleBooks: [LibraryBookItem] {
        if viewingRecentlyDeleted {
            let trash = recentlyDeleted.filter {
                switch sourceFilter {
                case .device: $0.isDevice
                case .server: !$0.isDevice
                case .all, .downloaded: true
                }
            }
            return applyLocalSearchAndFormat(to: trash).sorted {
                let left = $0.deletedAt ?? 0
                let right = $1.deletedAt ?? 0
                return left == right ? $0.id < $1.id : left > right
            }
        }
        let downloadedIDs = Set(downloadedBooks.map(\.id))

        if activeLibrary != nil {
            guard sourceFilter != .device else { return [] }
            let filter = currentQueryFilter
            let serverFiltered = serverBookListing == .paginated(filter)
            var books = sourceFilter == .downloaded ? serverBooks.filter { downloadedIDs.contains($0.id) } : serverBooks
            if !serverFiltered {
                let membership = DeviceCatalogStore.Filter(categoryPath: filter.categoryPath, tag: filter.tag, directCategory: filter.categoryDirectOnly)
                books = (try? deviceCatalog.matchingServerBooks(books, filter: membership)) ?? []
            }
            let items = applyLocalSearchAndFormat(to: books.map {
                .server($0, downloaded: downloadedIDs.contains($0.id))
            }, serverFiltered: serverFiltered)
            return serverBookListing == .mirror ? sortItemsLocally(items) : items
        }

        let showDevice = sourceFilter == .all || sourceFilter == .device
        let showServer = selectedShelf?.id.hasPrefix("device:") != true &&
            (sourceFilter == .all || sourceFilter == .server || sourceFilter == .downloaded)

        var items: [LibraryBookItem] = []

        if showDevice {
            let shelfID = selectedShelf.map { $0.id.hasPrefix("device:") ? $0.id : accountShelfKey($0.id) ?? $0.id }
            let filter = DeviceCatalogStore.Filter(shelfId: shelfID, categoryPath: selectedCategory?.path, tag: selectedTag?.name)
            let hasDirectoryFilter = shelfID != nil || selectedCategory != nil || selectedTag != nil
            let matched = hasDirectoryFilter
                ? (try? deviceCatalog.matchingIDs(deviceCatalogSnapshot, books: deviceBooks, filter: filter)) ?? []
                : deviceTaxonomy.visibleIDs
            let localItems: [LibraryBookItem] = deviceBooks.filter {
                matched.contains($0.id.uuidString) && deviceTaxonomy.visibleIDs.contains($0.id.uuidString)
            }.map {
                .device($0, readStatus: deviceReadStatuses[$0.id] ?? .idle)
            }
            items.append(contentsOf: applyLocalSearchAndFormat(to: localItems))
        }

        if showServer {
            let filter = currentQueryFilter
            let membership = DeviceCatalogStore.Filter(shelfId: filter.shelfId, categoryPath: filter.categoryPath, tag: filter.tag)
            let offlineByID = Dictionary(downloadedBooks.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
            var listed = sourceFilter == .downloaded ? serverBooks.filter { downloadedIDs.contains($0.id) } : serverBooks
            // A loaded catalog already defines which books belong in this list.
            if serverBookListing == .none {
                let listedIDs = Set(listed.map(\.id))
                listed += downloadedBooks.filter { !listedIDs.contains($0.id) }
            }
            let serverFiltered = serverBookListing == .paginated(filter)
            let matching = serverFiltered ? listed : (try? deviceCatalog.matchingServerBooks(listed, filter: membership)) ?? []
            items.append(contentsOf: applyLocalSearchAndFormat(to: matching.map { book in
                .server(mergingDownloadProgress(into: book, from: offlineByID[book.id]), downloaded: downloadedIDs.contains(book.id))
            }, serverFiltered: serverFiltered))
        }

        return sortItemsLocally(items)
    }

    private func applyLocalSearchAndFormat(to items: [LibraryBookItem], serverFiltered: Bool = false) -> [LibraryBookItem] {
        let query = searchText.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let hiddenLookup = (!viewingRecentlyDeleted && !showsHiddenBooks) ? makeHiddenServerLookup() : nil
        return items.filter { item in
            if let hiddenLookup {
                if item.deviceBook?.hidden == true { return false }
                if let serverBook = item.serverBook, hiddenLookup.isHidden(serverBook) { return false }
            }
            if let authorFilter, !serverFiltered {
                let authors = item.deviceBook?.authors ?? item.serverBook?.authors ?? item.author.map { [$0] } ?? []
                if !authors.contains(where: { $0.localizedCaseInsensitiveCompare(authorFilter) == .orderedSame }) { return false }
            }
            if let seriesFilter, !serverFiltered {
                let series = item.deviceBook?.effectiveMetadata.series ?? item.serverBook?.sharedMetadata?.series
                    ?? item.serverBook?.meta?.bookmeta?.series
                if series?.localizedCaseInsensitiveCompare(seriesFilter) != .orderedSame { return false }
            }
            if let formatFilter, item.format.lowercased() != formatFilter.lowercased() {
                return false
            }
            if !viewingRecentlyDeleted, let readStatusFilter, item.serverBook?.sharedLibraryId == nil, item.readStatus != readStatusFilter {
                return false
            }
            if !query.isEmpty && !serverFiltered {
                let titleAndAuthors = ([item.title] + item.allAuthors).joined(separator: " ")
                if titleAndAuthors.lowercased().contains(query) { return true }
                guard let book = item.serverBook else { return false }
                let metadata = book.sharedMetadata ?? book.meta?.bookmeta
                let metadataFields: [String?] = [book.format, metadata?.description, metadata?.series,
                                                  metadata?.publisher, metadata?.isbn]
                var fields = metadataFields.compactMap { $0 }
                fields.append(contentsOf: metadata?.subjects ?? [])
                fields.append(contentsOf: book.tags ?? [])
                fields.append(contentsOf: book.categoryPath ?? [])
                return fields.contains { $0.lowercased().contains(query) }
            }
            return true
        }
    }

    private func sortItemsLocally(_ items: [LibraryBookItem]) -> [LibraryBookItem] {
        guard items.count > 1 else { return items }
        let rows: [DeviceCatalogStore.BookOrderValue] = items.map { item in
            switch sortBy {
            case .lastReadAt: return .init(id: item.id, number: item.lastReadAt.map(Double.init))
            case .createdAt: return .init(id: item.id, number: item.createdAt.map(Double.init))
            case .title: return .init(id: item.id, text: item.title)
            case .author: return .init(id: item.id, text: item.author)
            case .progress: return .init(id: item.id, number: item.progress)
            case .size: return .init(id: item.id, number: item.size.map(Double.init))
            }
        }
        guard let ids = try? deviceCatalog.orderBooks(rows, direction: sortOrder) else { return items }
        let byID = Dictionary(items.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        let ordered = ids.compactMap { byID[$0] }
        func pinned(_ item: LibraryBookItem) -> Bool {
            item.deviceBook?.pinned == true || item.serverBook?.pinnedAt != nil
        }
        return ordered.filter(pinned) + ordered.filter { !pinned($0) }
    }

    func showError(_ error: Error) {
        guard !BookDockServer.isCancellation(error) else { return }
        showToast(.error, BookDockServer.userFacingMessage(for: error))
    }

    func showToast(_ style: ToastMessage.Style, _ text: String) {
        toastTask?.cancel()
        withAnimation(.snappy) {
            toast = ToastMessage(style: style, text: text)
        }
        toastTask = Task { [weak self] in
            try? await Task.sleep(for: .seconds(2.8))
            guard !Task.isCancelled else { return }
            withAnimation(.snappy) {
                self?.toast = nil
            }
        }
    }

    func reloadDeviceBooks() {
        do {
            var books = try DeviceBook.list()
            var statuses: [UUID: ReaderReadStatus] = [:]
            for index in books.indices {
                if let records = try? DeviceReadingRecords(content: books[index].content).load() {
                    statuses[books[index].id] = records.status
                    books[index].lastReadAt = records.lastReadAt
                    books[index].readFraction = records.fraction
                }
            }
            deviceBooks = books
            deviceReadStatuses = statuses
            try reloadDeviceCatalog()
            try refreshReadingSummary()
        } catch {
            showError(error)
        }
    }

    func refreshReadingSummary() throws {
        let books = try deviceBooksInArchive()
        var records: [ReaderDeviceRecords] = []
        var statisticsBooks: [DeviceReadingStatistics.Book] = []
        var entries: [ArchiveBookEntry] = []
        for book in books {
            let record = try DeviceReadingRecords(content: book.content).load()
            records.append(record)
            statisticsBooks.append(deviceStatisticsBook(book, record))
            let duration = record.sessions.reduce(record.undatedSeconds) { $0 + $1.durationSeconds }
            let highlights = record.marks.filter { $0.type == .highlight }.count
            let ideas = record.marks.filter { $0.type == .note }.count
            let bookmarks = record.marks.filter { $0.type == .bookmark }.count
            if duration > 0 || !record.marks.isEmpty || record.review != nil {
                let uniqueDays = ReaderTime.dailyTotals(record.sessions).values.filter { $0 >= 60 }.count
                let latestSessionMs = record.sessions.compactMap { $0.endedAt ?? $0.startedAt }.max()
                let lastActivity = max(record.lastReadAt ?? 0, latestSessionMs ?? 0, record.review?.updatedAt ?? 0)
                entries.append(ArchiveBookEntry(
                    id: "device:\(book.id.uuidString)",
                    title: book.title,
                    author: book.authors?.first,
                    format: book.format,
                    readStatus: record.status,
                    progress: record.fraction.map { $0 * 100 },
                    durationSeconds: duration,
                    readingDays: uniqueDays > 0 ? uniqueDays : nil,
                    highlights: highlights,
                    ideas: ideas,
                    bookmarks: bookmarks,
                    lastActivityAt: lastActivity > 0 ? lastActivity : book.createdAt,
                    isDevice: true,
                    isImported: false,
                    isCatalogRemoved: book.catalogRemoved == true || book.deletedAt != nil,
                    deviceBookID: book.id,
                    serverBookID: nil,
                    coverKey: nil,
                    paletteSeed: book.id.uuidString,
                    customPaletteId: nil,
                    reviews: record.review == nil ? 0 : 1
                ))
            }
        }
        for entry in try DeviceHistoryImport.entries() {
            entries.append(ArchiveBookEntry(id: entry.id, title: entry.title, author: entry.author, format: "epub",
                readStatus: nil, progress: nil, durationSeconds: entry.durationSeconds, readingDays: nil,
                highlights: entry.marks.filter { $0.type == .highlight }.count, ideas: entry.marks.filter { $0.type == .note }.count,
                bookmarks: 0, lastActivityAt: entry.lastActivityAt, isDevice: true, isImported: true,
                isCatalogRemoved: false, deviceBookID: nil, serverBookID: nil, coverKey: nil,
                paletteSeed: entry.id, customPaletteId: nil))
            statisticsBooks.append(.init(id: entry.id, title: entry.title, author: entry.author,
                                         records: entry.records, undatedSeconds: entry.durationSeconds))
        }
        deviceArchiveEntries = entries
        deviceTimerExpiry = records.compactMap { $0.automaticDraft?.expiresAt }.min()
        let today = Self.today
        let local = DeviceReadingStatistics.make(statisticsBooks, from: nil, to: nil, yearFrom: today, today: today).summary
        readingSummary = try deviceCatalog.mergeReadingSummary(remote: serverReadingSummary, device: local)
    }

    private func archiveEntry(from item: BookDockServer.ServerArchiveBook) -> ArchiveBookEntry {
        ArchiveBookEntry(
            id: "server:\(item.bookVersionId)",
            title: item.title ?? bookDockText("未命名书籍"),
            author: item.author,
            format: item.format ?? "epub",
            readStatus: item.readStatus,
            progress: item.progress,
            durationSeconds: item.durationSeconds ?? 0,
            readingDays: item.readingDays,
            highlights: item.highlights,
            ideas: item.ideas,
            bookmarks: item.bookmarks,
            lastActivityAt: item.lastRecordAt,
            isDevice: false,
            isImported: item.imported == true,
            isCatalogRemoved: false,
            deviceBookID: nil,
            serverBookID: item.bookVersionId,
            coverKey: item.coverKey,
            paletteSeed: item.coverPaletteKey ?? item.bookVersionId,
            customPaletteId: item.coverPaletteId,
            reviews: item.reviews,
            firstRecordAt: item.firstRecordAt,
            lastRecordAt: item.lastRecordAt,
            referenceDurationSeconds: item.referenceDurationSeconds ?? 0,
            coverURL: item.coverUrl,
            missingTitle: item.title == nil
        )
    }

    var archiveBooks: [ArchiveBookEntry] {
        (deviceArchiveEntries + serverArchiveBooks.map(archiveEntry(from:))).sorted {
            ($0.lastActivityAt ?? 0, $0.durationSeconds, $0.id) > ($1.lastActivityAt ?? 0, $1.durationSeconds, $1.id)
        }
    }

    var archiveTagNames: [String] {
        Set(tags.map(\.name) + deviceCatalogSnapshot.membership.values.flatMap(\.tags))
            .sorted { $0.localizedCompare($1) == .orderedAscending }
    }

    func localArchiveBooks(matching query: ArchiveBookQuery) throws -> [ArchiveBookEntry] {
        let imports = try DeviceHistoryImport.entries()
        let catalog = try deviceCatalog.load()
        return try deviceArchiveEntries.compactMap { original in
            guard query.trimmedSearch.isEmpty || original.title.lowercased().contains(query.trimmedSearch.lowercased()),
                  query.statuses.isEmpty || original.readStatus.map(query.statuses.contains) == true else { return nil }
            if let tag = query.tag {
                guard let id = original.deviceBookID,
                      catalog.membership[id.uuidString]?.tags.contains(tag) == true else { return nil }
            }

            var entry = original
            let records: ReaderDeviceRecords
            if let deviceID = entry.deviceBookID {
                let book = try DeviceLibrary.book(deviceID)
                records = try DeviceReadingRecords(content: book.content).load()
            } else if let imported = imports.first(where: { $0.id == entry.id }) {
                records = imported.records
            } else {
                return nil
            }

            let marks = records.marks.filter { query.scope.contains(timestamp: $0.createdAt) }
            let review = records.review.flatMap { query.scope.contains(timestamp: $0.createdAt) ? $0 : nil }
            entry.highlights = marks.filter { $0.type == .highlight }.count
            entry.ideas = marks.filter { $0.type == .note }.count
            entry.bookmarks = marks.filter { $0.type == .bookmark }.count
            entry.reviews = review == nil ? 0 : 1
            if query.scope.isBounded {
                let daily = query.scope.dailyTotals(records.sessions)
                entry.durationSeconds = daily.values.reduce(0, +)
                entry.readingDays = daily.values.filter { $0 >= 60 }.count
            }
            guard (entry.rankedDuration > 0 || entry.totalNotes > 0),
                  query.kinds.isEmpty || query.count(entry) > 0 else { return nil }

            var clocks = marks.compactMap { mark in
                query.kinds.isEmpty || query.kinds.contains(ArchiveRecordKind(mark.type)) ? mark.createdAt : nil
            }
            if let review, query.kinds.isEmpty || query.kinds.contains(.review) { clocks.append(review.createdAt) }
            entry.firstRecordAt = clocks.min()
            entry.lastRecordAt = clocks.max()
            return entry
        }
    }

    func accountArchiveBooks(matching query: ArchiveBookQuery) async throws -> [ArchiveBookEntry] {
        guard let connection = server else { return [] }
        let items = try await connection.archiveBooks(matching: query)
        guard server === connection, !Task.isCancelled else { throw CancellationError() }
        return items.map(archiveEntry(from:))
    }

    var archiveTotals: (highlights: Int, ideas: Int, bookmarks: Int, books: Int) {
        let all = archiveBooks
        let highlights = all.reduce(0) { $0 + $1.highlights }
        let ideas = all.reduce(0) { $0 + $1.ideas }
        let bookmarks = all.reduce(0) { $0 + $1.bookmarks }
        return (highlights, ideas, bookmarks, all.count)
    }

    func resolveLibraryItem(for entry: ArchiveBookEntry) -> LibraryBookItem? {
        guard entry.isOpenable else { return nil }
        if let deviceID = entry.deviceBookID,
           let book = deviceBooks.first(where: { $0.id == deviceID }) {
            return .device(book, readStatus: deviceReadStatuses[book.id] ?? .idle)
        }
        if let serverID = entry.serverBookID {
            let downloaded = downloadedBooks.contains(where: { $0.id == serverID })
            if let book = serverBooks.first(where: { $0.id == serverID }) {
                return .server(book, downloaded: downloaded)
            }
            if let offline = downloadedBooks.first(where: { $0.id == serverID }) {
                return .server(offline, downloaded: true)
            }
        }
        return nil
    }

    func archiveEntry(for book: LibraryBookItem) -> ArchiveBookEntry? {
        switch book {
        case .device(let deviceBook, _):
            if let existing = deviceArchiveEntries.first(where: { $0.deviceBookID == deviceBook.id }) {
                return existing
            }
            guard let record = try? DeviceReadingRecords(content: deviceBook.content).load() else { return nil }
            let duration = record.sessions.reduce(record.undatedSeconds) { $0 + $1.durationSeconds }
            guard duration > 0 || !record.marks.isEmpty || record.review != nil else { return nil }
            return ArchiveBookEntry(
                id: "device:\(deviceBook.id.uuidString)",
                title: deviceBook.title,
                author: deviceBook.authors?.first,
                format: deviceBook.format,
                readStatus: record.status,
                progress: record.fraction.map { $0 * 100 },
                durationSeconds: duration,
                readingDays: ReaderTime.dailyTotals(record.sessions).values.filter { $0 >= 60 }.count,
                highlights: record.marks.filter { $0.type == .highlight }.count,
                ideas: record.marks.filter { $0.type == .note }.count,
                bookmarks: record.marks.filter { $0.type == .bookmark }.count,
                lastActivityAt: record.lastReadAt,
                isDevice: true,
                isImported: false,
                isCatalogRemoved: false,
                deviceBookID: deviceBook.id,
                serverBookID: nil,
                coverKey: nil,
                paletteSeed: deviceBook.id.uuidString,
                customPaletteId: nil,
                reviews: record.review == nil ? 0 : 1
            )
        case .server(let serverBook, _):
            return archiveBooks.first(where: { $0.serverBookID == serverBook.id })
        }
    }

    func archiveEntryOrPlaceholder(for book: LibraryBookItem) -> ArchiveBookEntry {
        if let existing = archiveEntry(for: book) {
            return existing
        }
        switch book {
        case .device(let deviceBook, let readStatus):
            return ArchiveBookEntry(
                id: "device:\(deviceBook.id.uuidString)",
                title: deviceBook.title,
                author: deviceBook.authors?.first,
                format: deviceBook.format,
                readStatus: readStatus,
                progress: deviceBook.readFraction.map { $0 * 100 },
                durationSeconds: 0,
                readingDays: 0,
                highlights: 0,
                ideas: 0,
                bookmarks: 0,
                lastActivityAt: deviceBook.lastReadAt,
                isDevice: true,
                isImported: false,
                isCatalogRemoved: false,
                deviceBookID: deviceBook.id,
                serverBookID: nil,
                coverKey: nil,
                paletteSeed: deviceBook.id.uuidString,
                customPaletteId: nil
            )
        case .server(let serverBook, _):
            return ArchiveBookEntry(
                id: "server:\(serverBook.id)",
                title: serverBook.title,
                author: serverBook.author,
                format: serverBook.format,
                readStatus: serverBook.readStatus,
                progress: serverBook.progress,
                durationSeconds: 0,
                readingDays: 0,
                highlights: 0,
                ideas: 0,
                bookmarks: 0,
                lastActivityAt: serverBook.lastReadAt,
                isDevice: false,
                isImported: false,
                isCatalogRemoved: false,
                deviceBookID: nil,
                serverBookID: serverBook.id,
                coverKey: serverBook.coverKey,
                paletteSeed: serverBook.coverPaletteKey ?? serverBook.id,
                customPaletteId: serverBook.coverPaletteId
            )
        }
    }

    func archiveReadingContent(for entry: ArchiveBookEntry) -> ReadingContent? {
        if let deviceID = entry.deviceBookID {
            return try? DeviceLibrary.book(deviceID).content
        }
        if let serverID = entry.serverBookID, let server, let account = server.account {
            let revision = downloadedBooks.first(where: { $0.id == serverID })?.revisionId
                ?? serverBooks.first(where: { $0.id == serverID })?.revisionId
                ?? ""
            return .server(instance: account.instance, accountID: account.id, bookVersionID: serverID, revisionID: revision)
        }
        return nil
    }

    func refreshArchive() async {
        let requestID = UUID()
        archiveRefreshID = requestID
        archiveRefreshing = true
        defer {
            if archiveRefreshID == requestID {
                archiveRefreshing = false
            }
        }
        let previousServerBooks = serverArchiveBooks
        let previousRemoteDaily = archiveRemoteDaily
        let previousLocalDaily = recentDailyReading
        try? refreshReadingSummary()
        let weekRange = Self.currentWeekRange()
        let localDaily = localDailyReading(from: weekRange.from, to: weekRange.to)
        guard let connection = server else {
            recentDailyReading = localDaily
            archiveHasSnapshot = true
            archiveOfflineFallback = false
            if localDaily != previousLocalDaily {
                archiveRevision += 1
                archiveStatsCache.invalidateAll(discard: false)
                archiveBookDetailCache.invalidateAll(discard: false)
            }
            return
        }
        let account = connection.account
        if archiveDailyWeek != weekRange.from { recentDailyReading = localDaily }
        func isCurrent() -> Bool {
            !Task.isCancelled && archiveRefreshID == requestID && server === connection && connection.account == account
        }

        async let home: Void? = try? refreshReadingHome()
        async let books = connection.archiveBooks()
        async let daily = connection.readingDaily(from: weekRange.from, to: weekRange.to)
        var offline = false
        var accessDenied = false
        do {
            let fetched = try await books
            guard isCurrent() else { return }
            serverArchiveBooks = fetched
        } catch {
            guard isCurrent() else { return }
            if (error as? ServerError)?.deniesAccess == true {
                serverArchiveBooks = []
                accessDenied = true
            }
            offline = BookDockServer.isTransportFailure(error)
        }
        do {
            let fetched = try await daily
            guard isCurrent() else { return }
            archiveRemoteDaily = fetched
            archiveDailyWeek = weekRange.from
        } catch {
            guard isCurrent() else { return }
            if (error as? ServerError)?.deniesAccess == true {
                archiveRemoteDaily = []
                archiveDailyWeek = nil
                accessDenied = true
            }
            offline = offline || BookDockServer.isTransportFailure(error)
        }
        let currentLocal = localDailyReading(from: weekRange.from, to: weekRange.to)
        if archiveDailyWeek == weekRange.from {
            if let merged = try? deviceCatalog.mergeDailyReading(remote: archiveRemoteDaily, device: currentLocal) {
                recentDailyReading = merged
            }
        } else {
            recentDailyReading = currentLocal
        }
        archiveOfflineFallback = offline
        _ = await home
        guard isCurrent() else { return }
        if accessDenied, let account {
            ArchiveSnapshotCache.shared.clear(for: account)
            archiveHasSnapshot = false
            archiveRevision += 1
            archiveStatsCache.invalidateAll(discard: true)
            archiveBookDetailCache.invalidateAll(discard: true)
        } else if !offline {
            archiveHasSnapshot = true
            persistArchiveSnapshot(for: account)
            let changed = serverArchiveBooks != previousServerBooks
                || archiveRemoteDaily != previousRemoteDaily
                || recentDailyReading != previousLocalDaily
            if changed {
                archiveRevision += 1
                archiveStatsCache.invalidateAll(discard: false)
                archiveBookDetailCache.invalidateAll(discard: false)
            }
        }
    }

    private func archiveStatsCacheKey(from: String?, to: String?, includeYearlyHeatmap: Bool) -> String {
        let scope = server?.account.map { "\($0.instance.absoluteString)|\($0.id)" } ?? "local"
        return "\(scope)|\(from ?? "")|\(to ?? "")|\(includeYearlyHeatmap)"
    }

    func cachedArchiveStats(from: String?, to: String?, includeYearlyHeatmap: Bool) -> ArchiveStatsSnapshot? {
        archiveStatsCache.cachedValue(for: archiveStatsCacheKey(from: from, to: to, includeYearlyHeatmap: includeYearlyHeatmap))
    }

    func loadArchiveStats(from: String?, to: String?, includeYearlyHeatmap: Bool, force: Bool = false) async throws -> ArchiveStatsSnapshot {
        let key = archiveStatsCacheKey(from: from, to: to, includeYearlyHeatmap: includeYearlyHeatmap)
        let connection = server
        return try await archiveStatsCache.read(for: key, force: force) {
            let today = Self.today
            let yearAgo = Self.dayString(daysOffset: -364)
            let local = self.localArchiveStats(from: from, to: to, yearFrom: includeYearlyHeatmap ? yearAgo : nil, today: today)
            guard let connection else { return local }
            do {
                async let summaryTask = connection.readingSummary(today: today, from: from, to: to)
                async let dailyTask = connection.readingDaily(from: from, to: to, includeMetrics: true)
                async let hourlyTask = connection.readingHourly(from: from, to: to)
                async let byBookTask = connection.readingByBook(from: from, to: to)
                async let byCategoryTask = connection.readingByCategory(from: from, to: to)
                async let byTagTask = connection.readingByTag(from: from, to: to)
                async let yearlyTask: [BookDockServer.ReadingDailyItem] = includeYearlyHeatmap
                    ? connection.readingDaily(from: yearAgo, to: today) : []
                let remote = try await ArchiveStatsSnapshot(summary: summaryTask, daily: dailyTask, yearlyDaily: yearlyTask,
                    hourly: hourlyTask, byBook: byBookTask, byCategory: byCategoryTask, byTag: byTagTask)
                guard self.server === connection, !Task.isCancelled else { throw CancellationError() }
                return try self.deviceCatalog.mergeReadingStats(remote: remote, device: local)
            } catch where BookDockServer.isTransportFailure(error) {
                guard self.server === connection, !Task.isCancelled else { throw CancellationError() }
                return local
            }
        }
    }

    func cacheArchiveEpubWordCounts() async -> Bool {
        let books = (try? deviceBooksInArchive()) ?? deviceBooks
        var changed = false
        for book in books where book.format == "epub" && DeviceReadingStatistics.contentWordCount(book) == nil {
            if Task.isCancelled { return changed }
            guard let records = try? DeviceReadingRecords(content: book.content).load(),
                  !records.sessions.isEmpty else { continue }
            if await DeviceReadingStatistics.cacheEpubWordCount(book) != nil { changed = true }
        }
        return changed
    }

    private func localDailyReading(from: String?, to: String?) -> [BookDockServer.ReadingDailyItem] {
        var byDate: [String: Int] = [:]
        for book in (try? deviceBooksInArchive()) ?? deviceBooks {
            guard let record = try? DeviceReadingRecords(content: book.content).load() else { continue }
            for (date, seconds) in ReaderTime.dailyTotals(record.sessions) {
                if let from, date < from { continue }
                if let to, date > to { continue }
                byDate[date, default: 0] += seconds
            }
        }
        return byDate.keys.sorted().map { BookDockServer.ReadingDailyItem(date: $0, durationSeconds: byDate[$0] ?? 0) }
    }

    private func deviceBooksInArchive() throws -> [DeviceBook] {
        try (DeviceBook.list(includeRemoved: true) + DeviceBook.list(deleted: true))
            .filter { $0.removeReadingData != true }
    }

    private func deviceStatisticsBook(_ book: DeviceBook, _ records: ReaderDeviceRecords) -> DeviceReadingStatistics.Book {
        return .init(id: book.id.uuidString, title: book.title, author: book.authors?.first,
                     membership: deviceMembership(for: book), records: records,
                     undatedSeconds: records.undatedSeconds,
                     revision: book.content.revisionID, wordCount: DeviceReadingStatistics.contentWordCount(book))
    }

    private func localArchiveStats(from: String?, to: String?, yearFrom: String?, today: String) -> ArchiveStatsSnapshot {
        let books = (try? deviceBooksInArchive()) ?? deviceBooks
        let local = books.compactMap { book -> DeviceReadingStatistics.Book? in
            guard let records = try? DeviceReadingRecords(content: book.content).load() else { return nil }
            return deviceStatisticsBook(book, records)
        }
        let imported = ((try? DeviceHistoryImport.entries()) ?? []).map {
            DeviceReadingStatistics.Book(id: $0.id, title: $0.title, author: $0.author,
                                         records: $0.records, undatedSeconds: $0.durationSeconds)
        }
        return DeviceReadingStatistics.make(local + imported, from: from, to: to, yearFrom: yearFrom, today: today)
    }

    func applyDeviceHistory(_ preview: DeviceHistoryImport.Preview, selectedIDs: Set<String>, scope: ArchiveScope) throws -> Int {
        let changed = try DeviceHistoryImport.apply(preview, selectedIDs: selectedIDs, scope: scope)
        try refreshReadingSummary()
        return changed
    }

    @discardableResult
    func mountDeviceHistory(_ preview: LocalArchiveMount.Preview) throws -> LocalArchiveMountResult {
        let result = try LocalArchiveMount.mount(preview)
        archiveBookDetailCache.invalidateAll(discard: true)
        try refreshReadingSummary()
        return result
    }

    func clearDeviceHistory(_ entry: ArchiveBookEntry, scope: ArchiveScope) throws -> Bool {
        guard entry.isImported, entry.isDevice else { throw ReaderServiceError.invalidInput }
        let remaining = try DeviceHistoryImport.clear(entry.id, scope: scope)
        try refreshReadingSummary()
        return remaining
    }

    func applyDeviceLookup(bookID: UUID, reviewedMetadata: DeviceBookMetadata, cover: Data? = nil) throws {
        try DeviceLibrary.applyLookupMetadata(bookID, metadata: reviewedMetadata, cover: cover)
        reloadDeviceBooks()
    }

    private func archiveBookCacheKey(for entry: ArchiveBookEntry) -> String {
        if entry.isDevice { return "local|\(entry.id)" }
        let scope = server?.account.map { "\($0.instance.absoluteString)|\($0.id)" } ?? "disconnected"
        return "\(scope)|\(entry.id)"
    }

    private func archiveChaptersCacheKey(for entry: ArchiveBookEntry) -> String {
        if entry.isDevice, let deviceID = entry.deviceBookID, let book = try? DeviceLibrary.book(deviceID) {
            return "\(archiveBookCacheKey(for: entry))|\(book.content.revisionID)"
        }
        return archiveBookCacheKey(for: entry)
    }

    func cachedArchiveDetail(for entry: ArchiveBookEntry) -> ArchiveBookDetailData? {
        archiveBookDetailCache.cachedValue(for: archiveBookCacheKey(for: entry))
    }

    func cachedArchiveChapters(for entry: ArchiveBookEntry) -> [ArchiveChapter]? {
        archiveChaptersCache.cachedValue(for: archiveChaptersCacheKey(for: entry))
    }

    func loadArchiveChapters(for entry: ArchiveBookEntry, force: Bool = false) async throws -> [ArchiveChapter] {
        if entry.isDevice {
            guard let deviceID = entry.deviceBookID else { return [] }
            let key = archiveChaptersCacheKey(for: entry)
            return try await archiveChaptersCache.read(for: key, force: force) {
                let chapters = await Task.detached(priority: .userInitiated) {
                    guard let book = try? DeviceLibrary.book(deviceID),
                          book.deletedAt == nil, book.catalogRemoved != true else {
                        return [ArchiveChapter]()
                    }
                    return (try? LocalPublicationReader.archiveChapters(for: book)) ?? []
                }.value
                guard !Task.isCancelled else { throw CancellationError() }
                return chapters
            }
        }
        guard let server, let serverID = entry.serverBookID else { return [] }
        let key = archiveChaptersCacheKey(for: entry)
        let account = server.account
        return try await archiveChaptersCache.read(for: key, force: force) {
            let fetched = try await server.archiveChapters(bookID: serverID)
            guard self.server === server, server.account == account, !Task.isCancelled else { throw CancellationError() }
            return fetched
        }
    }

    func loadArchiveDetail(for entry: ArchiveBookEntry, force: Bool = false) async throws -> ArchiveBookDetailData {
        let key = archiveBookCacheKey(for: entry)
        return try await archiveBookDetailCache.read(for: key, force: force) {
            try await self.fetchArchiveDetail(for: entry)
        }
    }

    private func fetchArchiveDetail(for entry: ArchiveBookEntry) async throws -> ArchiveBookDetailData {
        if entry.isImported && entry.isDevice {
            guard let record = try DeviceHistoryImport.entries().first(where: { $0.id == entry.id }) else {
                throw ReaderServiceError.unavailable
            }
            let marks = record.marks.map { mark in
                ArchiveMarkItem(id: mark.id, type: mark.type, text: mark.text, note: mark.note, chapter: mark.chapter,
                                color: mark.color, createdAt: mark.createdAt, style: mark.style, locationAvailable: false,
                                contextText: mark.contextText, chapterHref: mark.chapterHref, importChapterIndex: mark.importChapterIndex)
            }
            return ArchiveBookDetailData(marks: marks, sessions: [], totalSeconds: record.durationSeconds, readingDays: 0, sourceAvailable: false)
        }
        if let deviceID = entry.deviceBookID {
            let book = try DeviceLibrary.book(deviceID)
            let record = try DeviceReadingRecords(content: book.content).load()
            let marks = record.marks.map(ArchiveMarkItem.init(from:))
            let sessions = record.sessions
            let byDate = ReaderTime.dailyTotals(sessions)
            let totalSeconds = byDate.values.reduce(0, +) + record.undatedSeconds
            let days = byDate.values.filter { $0 >= 60 }.count
            let statistics = deviceStatisticsBook(book, record)
            var wordsByDay: [String: Double] = [:]
            var progressByDay: [String: Double] = [:]
            var knownSessionCount = 0
            for session in sessions {
                if let progress = DeviceReadingStatistics.progressDelta(in: session, revision: statistics.revision) {
                    progressByDay[session.date, default: 0] += progress
                }
                guard let words = DeviceReadingStatistics.knownWords(in: session, book: statistics) else { continue }
                knownSessionCount += 1
                let buckets = session.buckets
                let seconds = buckets.reduce(0) { $0 + $1.seconds }
                guard seconds > 0 else { continue }
                for bucket in buckets {
                    wordsByDay[bucket.date, default: 0] += words * Double(bucket.seconds) / Double(seconds)
                }
            }
            let daily = byDate.keys.sorted().map {
                BookDockServer.ReadingDailyItem(date: $0, durationSeconds: byDate[$0, default: 0],
                                              totalWordsRead: wordsByDay[$0], progressDelta: progressByDay[$0])
            }
            let mappedCompletions = (record.completions ?? [])
                .sorted { $0.completedAt < $1.completedAt }
                .map {
                    ArchiveCompletionItem(
                        id: $0.id,
                        completedAt: $0.completedAt,
                        createdAt: $0.createdAt
                    )
                }
            let hourly = Self.deviceHourlyDistribution(from: sessions)
            return ArchiveBookDetailData(
                marks: marks,
                sessions: sessions,
                totalSeconds: totalSeconds,
                readingDays: days,
                daily: daily,
                hourly: hourly,
                completions: mappedCompletions,
                sourceAvailable: book.deletedAt == nil && book.catalogRemoved != true,
                totalWordsRead: wordsByDay.isEmpty ? nil : Int(wordsByDay.values.reduce(0, +).rounded()),
                wordState: knownSessionCount == 0 ? "unknown" : knownSessionCount < sessions.count ? "partial" : "known",
                earliestDate: daily.first?.date, deviceReview: record.review
            )
        }
        guard let server, let serverID = entry.serverBookID else {
            return ArchiveBookDetailData(marks: [], sessions: [], totalSeconds: entry.durationSeconds, readingDays: entry.readingDays ?? 0, sourceAvailable: resolveLibraryItem(for: entry) != nil)
        }
        let account = server.account
        async let recordsTask = server.archiveBookRecords(bookVersionID: serverID)
        async let overviewTask = server.readingBookOverview(bookID: serverID)
        let records = try await recordsTask
        let overview: BookDockServer.ReadingBookOverview?
        do {
            overview = try await overviewTask
        } catch let error as ServerError where error.httpStatus == 404 {
            overview = nil
        }
        guard self.server === server, server.account == account, !Task.isCancelled else { throw CancellationError() }
        let marks = records.annotations.map { item in
            ArchiveMarkItem(
                id: item.id,
                type: item.type,
                text: item.text ?? "",
                note: item.note,
                chapter: item.chapter,
                color: item.color ?? "yellow",
                createdAt: item.createdAt, style: item.style ?? "highlight", cfiRange: item.cfiRange, cfiAnchor: item.cfiAnchor,
                revisionID: item.revisionId, locationAvailable: item.locationAvailable, images: item.images,
                contextText: item.contextText, chapterHref: item.chapterHref, importChapterIndex: item.importChapterIndex,
                importLocator: item.importLocator, visibility: item.visibility
            )
        }
        if let overview {
            let mappedCompletions = overview.ledger.completions
                .sorted { $0.completedAt < $1.completedAt }
                .map {
                    ArchiveCompletionItem(
                        id: $0.id,
                        completedAt: $0.completedAt,
                        createdAt: $0.createdAt
                    )
                }
            return ArchiveBookDetailData(
                marks: marks,
                sessions: overview.sessions.items,
                totalSeconds: overview.stats.totalSeconds,
                readingDays: overview.stats.readingDays,
                daily: overview.stats.daily,
                hourly: overview.stats.hourly,
                completions: mappedCompletions,
                sourceAvailable: overview.ledger.sourceAvailable ?? (resolveLibraryItem(for: entry) != nil),
                nextSessionCursor: overview.sessions.nextCursor,
                remainingSeconds: overview.stats.remainingSeconds.map { Int($0.rounded()) },
                totalWordsRead: overview.stats.totalWordsRead,
                wordState: overview.stats.wordState,
                referenceDurationSeconds: overview.stats.referenceDurationSeconds,
                earliestDate: overview.ledger.earliestDate ?? overview.stats.daily.first?.date,
                instanceReviews: records.reviews ?? []
            )
        }
        return ArchiveBookDetailData(
            marks: marks, sessions: [], totalSeconds: entry.durationSeconds, readingDays: entry.readingDays ?? 0,
            sourceAvailable: resolveLibraryItem(for: entry) != nil, instanceReviews: records.reviews ?? []
        )
    }

    private static func deviceHourlyDistribution(from sessions: [ReaderTime]) -> [BookDockServer.ReadingHourlyItem] {
        var secondsByHour = Array(repeating: 0, count: 24)
        var daysByHour = Array(repeating: Set<String>(), count: 24)
        for bucket in sessions.flatMap(\.buckets) {
            guard let hour = bucket.hour, (0...23).contains(hour), bucket.seconds > 0 else { continue }
            secondsByHour[hour] += bucket.seconds
            daysByHour[hour].insert(bucket.date)
        }
        return (0..<24).compactMap { hour in
            secondsByHour[hour] > 0
                ? BookDockServer.ReadingHourlyItem(hour: hour, durationSeconds: secondsByHour[hour], days: daysByHour[hour].count)
                : nil
        }
    }

    private static var today: String {
        dayString(daysOffset: 0)
    }

    static func dayString(daysOffset: Int, from base: Date = .now) -> String {
        let target = Calendar.current.date(byAdding: .day, value: daysOffset, to: base) ?? base
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter.string(from: target)
    }

    static func currentWeekRange(from base: Date = .now) -> (start: Date, from: String, to: String) {
        var cal = Calendar(identifier: .gregorian)
        cal.firstWeekday = 2
        let start = cal.dateInterval(of: .weekOfYear, for: base)?.start ?? cal.startOfDay(for: base)
        return (start, dayString(daysOffset: 0, from: start), dayString(daysOffset: 6, from: start))
    }

    func refreshSettingsData() async throws {
        guard let connection = server else { return }
        async let account = connection.currentAccount()
        async let policy = connection.instanceInfo()
        async let preferences = connection.preferences()
        async let version = try? connection.versionInfo()
        let result = try await (account, policy, preferences, version)
        guard server === connection else { return }
        activeAccount = result.0
        instance = result.1
        serverPreferences = result.2
        instanceVersion = result.3?.version
    }

    func refreshReadingHome() async throws {
        if let connection = server {
            async let recent = connection.books(filter: BookQueryFilter(sortBy: .lastReadAt, sortOrder: .desc, readStatus: .reading), limit: 24)
            async let summary = connection.readingSummary(today: Self.today)
            let books = try await recent
            guard server === connection else { return }
            serverRecentBooks = books
            let stats = try await summary
            guard server === connection else { return }
            serverReadingSummary = stats
            persistArchiveSnapshot(for: connection.account)
        }
        try refreshReadingSummary()
    }

    func storageUsage() throws -> (deviceBytes: Int64, downloadedBytes: Int64, downloads: [ServerBook]) {
        (try DeviceLibrary.storageBytes(in: DeviceBook.library),
         cachedServerBooks.reduce(0) { $0 + $1.bytes }, cachedServerBooks.map(\.book))
    }

    private func reloadDeviceCatalog(showHidden: Bool? = nil) throws {
        let snapshot = try deviceCatalog.load()
        deviceTaxonomy = try deviceCatalog.project(snapshot, books: deviceBooks, accountShelves: accountCatalogShelves,
                                                   showHidden: showHidden ?? showsHiddenBooks)
        deviceCatalogSnapshot = snapshot
    }

    func deviceMembership(for book: DeviceBook) -> DeviceCatalogMembership {
        deviceCatalogSnapshot.membership[book.id.uuidString] ?? DeviceCatalogMembership()
    }

    func setDeviceMembership(_ membership: DeviceCatalogMembership, for book: DeviceBook) throws {
        try deviceCatalog.setMembership(membership, for: book, accountShelfIDs: Set(accountCatalogShelves.map(\.id)))
        try reloadDeviceCatalog()
    }

    func createDeviceShelf(_ name: String) throws {
        try deviceCatalog.createShelf(name)
        try reloadDeviceCatalog()
    }

    func saveDeviceOrganization(_ organization: DeviceCatalogOrganization, expectedVersion: Int) throws {
        try deviceCatalog.saveOrganization(organization, expectedVersion: expectedVersion)
        try reloadDeviceCatalog()
    }

    enum FieldUpdate<Value> {
        case unchanged
        case set(Value)
    }

    func currentBookItem(for item: LibraryBookItem) -> LibraryBookItem {
        switch item {
        case .device(let book, _):
            if let fresh = deviceBooks.first(where: { $0.id == book.id }) {
                return .device(fresh, readStatus: deviceReadStatuses[fresh.id] ?? .idle)
            }
            return item
        case .server(let book, _):
            let downloaded = downloadedBooks.contains(where: { $0.id == book.id })
            if let fresh = serverBooks.first(where: {
                $0.id == book.id && $0.sharedLibraryId == book.sharedLibraryId && $0.sharedVersionLinkId == book.sharedVersionLinkId
            }) {
                return .server(fresh, downloaded: downloaded)
            }
            if book.sharedLibraryId == nil, let offline = downloadedBooks.first(where: { $0.id == book.id }) {
                return .server(offline, downloaded: true)
            }
            return .server(book, downloaded: downloaded)
        }
    }

    func isBookEditable(_ book: LibraryBookItem) -> Bool {
        if book.isDevice { return true }
        return book.serverBook?.sharedLibraryId == nil && activeLibrary == nil && server != nil
    }

    func canManageSharedLibrary(_ libraryID: String) -> Bool {
        guard server?.account != nil else { return false }
        let library = sharedLibraries.first { $0.id == libraryID } ?? (activeLibrary?.id == libraryID ? activeLibrary : nil)
        return library?.relation == "owner" || library?.relation == "admin"
    }

    func refreshSharedLibraryBooks(_ libraryID: String, using connection: BookDockServer) async {
        guard server === connection, activeLibrary?.id == libraryID, !viewingRecentlyDeleted else { return }
        filterTask?.cancel()
        do {
            try await reloadActiveContext(using: connection)
        } catch {
            guard server === connection, activeLibrary?.id == libraryID else { return }
            showToast(.warning, bookDockText("暂时无法刷新共享书库。"))
        }
    }

    func membership(for book: LibraryBookItem) -> (shelfID: String?, categoryPath: [String]?, tags: [String]) {
        switch book {
        case .device(let deviceBook, _):
            let raw = deviceMembership(for: deviceBook)
            let resolvedShelfID: String? = raw.shelfId.map { storedID in
                if storedID.hasPrefix("device:") { return storedID }
                return shelves.first { accountShelfKey($0.id) == storedID }?.id ?? storedID
            }
            return (resolvedShelfID, raw.categoryPath, raw.tags)
        case .server(let serverBook, _):
            return (serverBook.shelfId, serverBook.categoryPath, serverBook.tags ?? [])
        }
    }

    func shelfName(for shelfID: String?) -> String? {
        guard let shelfID else { return nil }
        if let account = shelves.first(where: { $0.id == shelfID }) { return account.name }
        if let device = deviceTaxonomy.shelves.first(where: { $0.id == shelfID }) { return device.name }
        return nil
    }

    func availableShelves(for book: LibraryBookItem) -> [ServerShelf] {
        let local = deviceTaxonomy.shelves.filter { $0.id.hasPrefix("device:") }
        if book.isDevice {
            return sortedDirectory(shelves + local, kind: .shelf)
        }
        return sortedDirectory(shelves, kind: .shelf)
    }

    func loadServerBookDetail(for bookID: String, force: Bool = false) async throws -> ServerBookDetail {
        guard let server else { throw ServerError.status(401) }
        let detail = try await server.cachedBookDetail(for: bookID, force: force)
        guard self.server === server else { throw CancellationError() }
        return detail
    }

    func collectSharedBook(_ book: ServerBook) async throws -> Bool {
        guard let server,
              let libraryID = book.sharedLibraryId ?? activeLibrary?.id,
              let versionLinkID = book.sharedVersionLinkId else {
            throw ServerError.invalidResponse
        }
        let alreadyExists = try await server.collectVersion(libraryID: libraryID, versionLinkID: versionLinkID)
        guard self.server === server else { throw CancellationError() }
        if let index = serverBooks.firstIndex(where: {
            $0.id == book.id && $0.sharedLibraryId == libraryID && $0.sharedVersionLinkId == versionLinkID
        }) {
            serverBooks[index].collected = true
        }
        return alreadyExists
    }

    func setReadStatus(_ status: ReaderReadStatus, for book: LibraryBookItem) async throws {
        switch book {
        case .device(let deviceBook, _):
            let records = try DeviceReadingRecords(content: deviceBook.content).apply(.status(status))
            deviceReadStatuses[deviceBook.id] = records.status
            reloadDeviceBooks()
        case .server(let serverBook, _):
            guard let server else { throw ServerError.status(401) }
            let updated = try await server.updateReadStatus(status, for: serverBook.id)
            guard self.server === server else { throw CancellationError() }
            replaceServerBook(updated)
            applyFilters()
        }
    }

    func updateBookOrganization(
        for book: LibraryBookItem,
        shelfID: FieldUpdate<String?> = .unchanged,
        categoryPath: FieldUpdate<[String]?> = .unchanged,
        tags: FieldUpdate<[String]> = .unchanged
    ) async throws {
        switch book {
        case .device(let deviceBook, _):
            var current = deviceMembership(for: deviceBook)
            if case .set(let newShelfID) = shelfID {
                if let newShelfID {
                    current.shelfId = newShelfID.hasPrefix("device:") ? newShelfID : (accountShelfKey(newShelfID) ?? newShelfID)
                } else {
                    current.shelfId = nil
                }
            }
            if case .set(let newCategory) = categoryPath {
                current.categoryPath = newCategory
            }
            if case .set(let newTags) = tags {
                current.tags = newTags
            }
            try setDeviceMembership(current, for: deviceBook)
        case .server(let serverBook, _):
            guard let server else { throw ServerError.status(401) }
            var org: [String: Any] = [:]
            if case .set(let newShelfID) = shelfID {
                org["shelfId"] = newShelfID as Any? ?? NSNull()
            }
            if case .set(let newCategory) = categoryPath {
                org["categoryPath"] = newCategory as Any? ?? NSNull()
            }
            if case .set(let newTags) = tags {
                org["tags"] = newTags
            }
            let updated = try await server.savePrivateBook(serverBook.id, organization: org)
            guard self.server === server else { throw CancellationError() }
            replaceServerBook(updated)
            applyFilters()
            await refreshServerTaxonomySilently()
        }
    }

    @discardableResult
    func updateBookMetadata(
        for book: LibraryBookItem,
        title: String,
        authors: [String],
        metadata: DeviceBookMetadata,
        rawBookmeta: [String: Any] = [:],
        isCollectedShared: Bool = false,
        descriptionChanged: Bool = true,
        categoryPath: FieldUpdate<[String]?> = .unchanged,
        tags: FieldUpdate<[String]> = .unchanged,
        cover: BookCoverChange = .unchanged,
        coverPaletteId: FieldUpdate<String?> = .unchanged
    ) async throws -> (book: ServerBook?, undo: CatalogUndo?) {
        var organization: [String: Any] = [:]
        if case .set(let path) = categoryPath { organization["categoryPath"] = path as Any? ?? NSNull() }
        if case .set(let names) = tags { organization["tags"] = names }
        switch book {
        case .device(let deviceBook, _):
            var membership = deviceMembership(for: deviceBook)
            if case .set(let path) = categoryPath { membership.categoryPath = path }
            if case .set(let names) = tags { membership.tags = names }
            let palettePatch: String?? = switch coverPaletteId {
            case .unchanged: nil
            case .set(let value): .some(value)
            }
            try DeviceLibrary.editFullMetadata(
                deviceBook.id,
                title: title,
                authors: authors,
                metadata: metadata,
                cover: cover,
                coverPaletteId: palettePatch
            ) {
                if !organization.isEmpty {
                    try deviceCatalog.setMembership(membership, for: deviceBook, accountShelfIDs: Set(accountCatalogShelves.map(\.id)))
                }
            }
            reloadDeviceBooks()
            return (nil, nil)
        case .server(let serverBook, _):
            guard let server else { throw ServerError.status(401) }
            let cleanTitle = title.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !cleanTitle.isEmpty else { throw PublicationError.invalid }
            let cleanAuthors = authors.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
            var bookPayload: [String: Any] = [
                "title": cleanTitle,
                "authors": cleanAuthors
            ]
            if case .set(let palette) = coverPaletteId {
                bookPayload["coverPaletteId"] = palette as Any? ?? NSNull()
            }
            func trimmed(_ value: String?) -> String? {
                let text = value?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                return text.isEmpty ? nil : text
            }
            if isCollectedShared {
                if descriptionChanged {
                    bookPayload["descriptionOverride"] = trimmed(metadata.description) as Any? ?? NSNull()
                }
            } else {
                var merged = rawBookmeta
                func setOrRemove(_ key: String, _ value: String?) {
                    if let text = trimmed(value) { merged[key] = text } else { merged.removeValue(forKey: key) }
                }
                setOrRemove("description", metadata.description)
                setOrRemove("publisher", metadata.publisher)
                setOrRemove("published", metadata.published)
                setOrRemove("language", metadata.language)
                setOrRemove("isbn", metadata.isbn)
                setOrRemove("series", metadata.series)
                if trimmed(metadata.series) != nil, let idx = metadata.seriesIndex {
                    merged["seriesIndex"] = idx
                } else {
                    merged.removeValue(forKey: "seriesIndex")
                }
                let cleanSubjects = (metadata.subjects ?? [])
                    .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
                    .filter { !$0.isEmpty }
                if cleanSubjects.isEmpty {
                    merged.removeValue(forKey: "subjects")
                } else {
                    merged["subjects"] = cleanSubjects
                }
                bookPayload["bookmeta"] = merged
            }
            let receipt = try await server.savePrivateBookReceipt(serverBook.id, book: bookPayload,
                organization: organization.isEmpty ? nil : organization, cover: cover)
            guard self.server === server else { throw CancellationError() }
            replaceServerBook(receipt.data)
            applyFilters()
            if !organization.isEmpty { await refreshServerTaxonomySilently() }
            return (receipt.data, receipt.undo)
        }
    }

    func resetBookMetadata(for book: LibraryBookItem) async throws {
        switch book {
        case .device(let deviceBook, _):
            try DeviceLibrary.restoreOriginalMetadata(deviceBook.id)
            reloadDeviceBooks()
        case .server(let serverBook, _):
            guard let server else { throw ServerError.status(401) }
            let updated = try await server.resetBookMetadata(serverBook.id)
            guard self.server === server else { throw CancellationError() }
            replaceServerBook(updated)
            applyFilters()
        }
    }

    @discardableResult
    func createShelf(name: String, forceDevice: Bool = false) async throws -> ServerShelf {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { throw PublicationError.invalid }
        if !forceDevice, let server {
            let created = try await server.createShelf(name: trimmed)
            guard self.server === server else { throw CancellationError() }
            shelves.append(created)
            try? reloadDeviceCatalog()
            return created
        }
        let created = try deviceCatalog.createShelf(trimmed)
        try reloadDeviceCatalog()
        return ServerShelf(id: created.id, name: created.name, pinned: created.pinned, hidden: created.hidden,
                           bookCount: 0, createdAt: created.createdAt, updatedAt: created.updatedAt)
    }

    func renameShelf(_ shelf: ServerShelf, to newName: String) async throws {
        let trimmed = newName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { throw PublicationError.invalid }
        if shelf.id.hasPrefix("device:") {
            try deviceCatalog.renameShelf(shelf.id, name: trimmed)
            try reloadDeviceCatalog()
        } else {
            guard let server else { throw ServerError.status(401) }
            var updated = try await server.renameShelf(shelf.id, name: trimmed)
            guard self.server === server else { throw CancellationError() }
            updated.bookCount = shelves.first(where: { $0.id == shelf.id })?.bookCount ?? updated.bookCount
            shelves = shelves.map { $0.id == shelf.id ? updated : $0 }
            try? reloadDeviceCatalog()
        }
        if selectedShelf?.id == shelf.id {
            selectedShelf = directoryShelves.first(where: { $0.id == shelf.id })
        }
    }

    func deleteShelf(_ shelf: ServerShelf) async throws {
        if shelf.id.hasPrefix("device:") {
            try deviceCatalog.deleteShelf(shelf.id)
            try reloadDeviceCatalog()
        } else {
            guard let server else { throw ServerError.status(401) }
            let localShelfID = accountShelfKey(shelf.id)
            try await server.deleteShelf(shelf.id)
            func clearingShelf(_ item: ServerBook) -> ServerBook {
                guard item.sharedLibraryId == nil, item.shelfId == shelf.id else { return item }
                var copy = item
                copy.shelfId = nil
                return copy
            }
            if self.server === server {
                shelves.removeAll { $0.id == shelf.id }
                serverBooks = serverBooks.map(clearingShelf)
                serverRecentBooks = serverRecentBooks.map(clearingShelf)
                downloadedBooks = downloadedBooks.map(clearingShelf)
            }
            defer { try? reloadDeviceCatalog() }
            if selectedShelf?.id == shelf.id, self.server === server {
                selectedShelf = nil
                applyFilters()
            }
            if let localShelfID { try deviceCatalog.clearShelfMembership(localShelfID) }
            return
        }
        if selectedShelf?.id == shelf.id {
            selectedShelf = nil
            applyFilters()
        }
    }

    private func replaceServerBook(_ updated: ServerBook) {
        if let index = serverBooks.firstIndex(where: { $0.id == updated.id && $0.sharedLibraryId == nil }) {
            serverBooks[index] = updated
        }
        if let index = serverRecentBooks.firstIndex(where: { $0.id == updated.id }) {
            serverRecentBooks[index] = updated
        }
        if let index = downloadedBooks.firstIndex(where: { $0.id == updated.id }) {
            downloadedBooks[index] = updated
        }
    }

    private func refreshServerTaxonomySilently() async {
        guard let server else { return }
        let privateLibraryID = privateLibrary?.id
        let account = server.account
        async let fetchedShelves = try? server.shelves(showHidden: true)
        async let fetchedTags = try? server.privateCatalogTags()
        async let fetchedCategories: (all: [ServerCategory], visible: [ServerCategory])? = {
            guard let libID = privateLibraryID else { return nil }
            return try? await server.privateCatalogCategories(in: libID)
        }()
        let (newShelves, newTags, newCategories) = await (fetchedShelves, fetchedTags, fetchedCategories)
        guard self.server === server, server.account == account, privateLibrary?.id == privateLibraryID else { return }
        if let newShelves {
            shelves = newShelves
            try? reloadDeviceCatalog()
        }
        if activeLibrary == nil {
            if let newTags { (tags, visiblePrivateTags) = newTags }
            if let newCategories { (categories, visiblePrivateCategories) = newCategories }
        }
    }

    func restoreServer() async {
        defer { isRestoringSession = false }
        guard server == nil else { return }
        do {
            guard let saved = try ServerSession.load() else { return }
            let connection = try BookDockServer(saved: saved)
            try activate(connection)
            isRestoringSession = false
            do { try await refreshAll() }
            catch where BookDockServer.isTransportFailure(error) {}
        } catch {
            showToast(.warning, bookDockText("无法恢复服务器会话"))
        }
    }

    var effectiveDisplayName: String {
        if let server {
            let name = activeAccount?.username ?? server.accountInfo?.username ?? ""
            if !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return name }
            return bookDockText("读者")
        }
        let localName = localProfile.displayName.trimmingCharacters(in: .whitespacesAndNewlines)
        return localName.isEmpty ? bookDockText("读者") : localName
    }

    var effectiveBio: String {
        if server != nil {
            return activeAccount?.bio?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        }
        return localProfile.bio.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    var effectiveAvatarKey: String? {
        server != nil ? activeAccount?.avatarKey : nil
    }

    var effectiveAvatarOverride: UIImage? {
        server == nil ? localAvatarImage : nil
    }

    var shareAuthorIdentity: ShareAuthorIdentity {
        .current(
            displayName: effectiveDisplayName,
            avatarKey: effectiveAvatarKey,
            localAvatarImage: effectiveAvatarOverride
        )
    }

    var profilePreferences: BookDockServer.ProfilePreferences {
        serverPreferences?.profile ?? BookDockServer.ProfilePreferences()
    }

    func updateLocalProfile(displayName: String, bio: String) {
        localProfile.displayName = displayName.trimmingCharacters(in: .whitespacesAndNewlines)
        localProfile.bio = bio.trimmingCharacters(in: .whitespacesAndNewlines)
        localProfile.save()
    }

    func saveLocalAvatar(_ rawData: Data) throws {
        localAvatarImage = try LocalProfile.saveAvatarImageData(rawData)
    }

    func removeLocalAvatar() {
        LocalProfile.removeAvatarImage()
        localAvatarImage = nil
    }

    private func resetLocalProfile() {
        LocalProfile.reset()
        localProfile = LocalProfile()
        localAvatarImage = nil
    }

    func updateProfilePreferences(
        isPublic: Bool? = nil,
        showPublicStats: Bool? = nil,
        showPublicShowcase: Bool? = nil,
        showPublicActivity: Bool? = nil
    ) async throws {
        guard let connection = server, let account = connection.account else {
            throw ServerError.status(401)
        }
        let updated = try await connection.updateProfilePreferences(
            isPublic: isPublic,
            showPublicStats: showPublicStats,
            showPublicShowcase: showPublicShowcase,
            showPublicActivity: showPublicActivity
        )
        if server === connection, connection.account == account {
            serverPreferences = updated
        }
    }

    func login(address: String, username: String, password: String) async {
        var activated: BookDockServer?
        await runBusy {
            let connection = try BookDockServer(address: address)
            try await connection.login(username: username, password: password)
            try self.activate(connection)
            self.resetLocalProfile()
            activated = connection
        }
        guard let connection = activated, self.server === connection else { return }
        showToast(.success, bookDockText("已连接到 BookDock"))
        loginRefreshTask?.cancel()
        loginRefreshTask = Task { [weak self] in
            guard let self, self.server === connection else { return }
            do {
                try await self.refreshAll()
            } catch where BookDockServer.isTransportFailure(error) {
                guard self.server === connection else { return }
                self.showToast(.warning, bookDockText("已登录，但暂时无法拉取书库"))
            } catch is CancellationError {
            } catch {
                guard self.server === connection else { return }
                self.showError(error)
            }
        }
    }

    func logout() async {
        guard let server else { return }
        await runBusy {
            if let account = server.account {
                try? ReaderAI.shared.clearPersonalConnections(for: account)
                DeviceTTSStore.shared.clearPersonalServices(for: account)
                MetadataSecrets.clear(scope: MetadataSecrets.accountScope(account))
            }
            try ServerSession.clear()
            self.resetAccountState()
            self.showToast(.info, bookDockText("已退出登录"))
            Task { try? await server.logout() }
        }
    }

    func updateAccountProfile(username: String? = nil, bio: String? = nil) async throws -> BookDockServer.Account {
        guard let server else { throw ServerError.status(401) }
        let result = try await server.updateProfile(username: username, bio: bio)
        guard self.server === server else { throw CancellationError() }
        activeAccount = result
        return result
    }

    func uploadAccountAvatar(_ file: URL) async throws -> BookDockServer.Account {
        guard let server else { throw ServerError.status(401) }
        let result = try await server.uploadAvatar(file)
        guard self.server === server else { throw CancellationError() }
        activeAccount = result
        return result
    }

    func deleteAccountAvatar() async throws -> BookDockServer.Account {
        guard let server else { throw ServerError.status(401) }
        let result = try await server.deleteAvatar()
        guard self.server === server else { throw CancellationError() }
        activeAccount = result
        return result
    }

    func changeAccountPassword(old: String, new: String) async throws {
        guard let server else { throw ServerError.status(401) }
        defer {
            if self.server === server, server.account == nil { resetAccountState() }
        }
        try await server.changePassword(old: old, new: new)
    }

    func refreshUnreadNotifications() async {
        guard let server, server.account != nil else {
            unreadNotificationCount = 0
            return
        }
        if let unread = try? await server.unreadNotifications(), self.server === server {
            unreadNotificationCount = unread.count
        }
    }

    private func resetAccountState() {
        cancelReaderOpen()
        if case .server? = publication?.content { publication = nil }
        CoverImageCache.shared.cancelAll()
        ReaderWebViewWarmup.resetSession()
        self.loginRefreshTask?.cancel()
        self.loginRefreshTask = nil
        self.readerPrefetchTask?.cancel()
        self.readerPrefetchTask = nil
        if let account = self.server?.account {
            ArchiveSnapshotCache.shared.clear(for: account)
        } else if let baseURL = self.server?.baseURL, let id = self.activeAccount?.id {
            ArchiveSnapshotCache.shared.clear(for: ServerAccount(instance: baseURL, id: id))
        }
        self.server?.clearSessionReads()
        self.remoteStore?.stop()
        self.filterTask?.cancel()
        self.catalogRequest = nil
        self.serverBookListing = .none
        self.loadedDirectoryID = nil
        self.refreshing = false
        self.remoteStore = nil
        self.downloadedBooks = []
        self.cachedServerBooks = []
        self.server = nil
        self.serverBooks = []
        self.privateLibrary = nil
        self.sharedLibraries = []
        self.shelves = []
        self.categories = []
        self.tags = []
        self.visiblePrivateCategories = []
        self.visiblePrivateTags = []
        self.activeLibrary = nil
        self.selectedShelf = nil
        self.selectedCategory = nil
        self.selectedTag = nil
        if self.sourceFilter == .server || self.sourceFilter == .downloaded { self.sourceFilter = .all }
        self.activeAccount = nil
        self.resetLocalProfile()
        self.unreadNotificationCount = 0
        self.instance = nil
        self.instanceVersion = nil
        self.serverPreferences = nil
        self.serverRecentBooks = []
        self.serverReadingSummary = nil
        self.serverArchiveBooks = []
        self.archiveRefreshID = nil
        self.archiveRefreshing = false
        self.archiveHasSnapshot = false
        self.archiveDailyWeek = nil
        self.archiveRemoteDaily = []
        self.recentDailyReading = []
        self.archiveOfflineFallback = false
        self.archiveStatsCache.invalidateAll(discard: true)
        self.archiveBookDetailCache.invalidateAll(discard: true)
        self.archiveChaptersCache.invalidateAll(discard: true)
        self.recentlyDeleted = self.recentlyDeleted.filter(\.isDevice)
        try? self.reloadDeviceCatalog()
        try? self.refreshReadingSummary()
    }

    func refreshAll() async throws {
        guard let server else { return }
        let showHidden = showsHiddenBooks
        let currentSortBy = sortBy
        let currentSortOrder = sortOrder
        if activeLibrary == nil, !viewingRecentlyDeleted,
           let home = try? await server.catalogHome(showHidden: showHidden, sortBy: currentSortBy, sortOrder: currentSortOrder) {
            guard self.server === server, !Task.isCancelled, activeLibrary == nil, !viewingRecentlyDeleted else { return }
            try server.acceptAccount(home.session)
            activeAccount = home.session
            instance = home.instance
            serverPreferences = home.settings
            let homes = home.libraries
            if let fetched = homes.first(where: { $0.type == "private" }), let current = privateLibrary,
               current.id == fetched.id, (current.updatedAt ?? 0) > (fetched.updatedAt ?? 0) {
                var library = fetched
                library.name = current.name
                library.updatedAt = current.updatedAt
                privateLibrary = library
            } else {
                privateLibrary = homes.first { $0.type == "private" }
            }
            sharedLibraries = homes.filter { $0.type == "shared" }
            shelves = home.shelves
            categories = home.categories
            visiblePrivateCategories = home.visibleCategories
            tags = home.tags
            visiblePrivateTags = home.visibleTags
            loadedDirectoryID = privateLibrary?.id
            serverRecentBooks = home.recent.filter(\.readable)
            scheduleTopRecentPrefetch(using: server)
            cacheLibraries(for: server.account)
            try reloadDeviceCatalog()
            try refreshDownloads()
            let homeFilter = BookQueryFilter(sortBy: currentSortBy, sortOrder: currentSortOrder, showHidden: showHidden)
            if serverBooks.isEmpty && currentQueryFilter == homeFilter {
                serverBooks = home.books.data.filter(\.readable)
                serverBookListing = .paginated(homeFilter)
            }
            Task { [weak self] in
                guard let self else { return }
                async let stats = try? server.readingSummary(today: Self.today)
                async let appVersion = try? server.versionInfo()
                let background = await (stats, appVersion)
                guard self.server === server, !Task.isCancelled else { return }
                self.serverReadingSummary = background.0 ?? self.serverReadingSummary
                self.instanceVersion = background.1?.version ?? self.instanceVersion
                try? self.refreshReadingSummary()
                if background.0 != nil {
                    self.persistArchiveSnapshot(for: server.account)
                }
            }
            try await reloadActiveContext(using: server, includeDirectory: false)
            return
        }
        try Task.checkCancellation()
        guard self.server === server else { return }
        async let libsTask = server.allLibraries()
        async let shelvesTask = server.shelves(showHidden: true)
        let libs = try await libsTask
        let fetchedShelves: [ServerShelf]?
        do {
            fetchedShelves = try await shelvesTask
        } catch {
            fetchedShelves = (error as? ServerError)?.deniesAccess == true ? [] : nil
        }
        guard self.server === server, !Task.isCancelled else { return }
        if let fetched = libs.privateLibrary, let current = privateLibrary, current.id == fetched.id,
           (current.updatedAt ?? 0) > (fetched.updatedAt ?? 0) {
            var library = fetched
            library.name = current.name
            library.updatedAt = current.updatedAt
            privateLibrary = library
        } else {
            privateLibrary = libs.privateLibrary
        }
        sharedLibraries = libs.shared
        cacheLibraries(for: server.account)
        if let fetchedShelves { shelves = fetchedShelves }
        try reloadDeviceCatalog()

        if let activeLibrary, !sharedLibraries.contains(where: { $0.id == activeLibrary.id }) {
            self.activeLibrary = nil
            self.serverBooks = []
            self.serverBookListing = .none
            self.categories = []
            self.tags = []
            self.loadedDirectoryID = nil
        }

        try await reloadActiveContext(using: server)
        guard self.server === server, !Task.isCancelled else { return }
        try refreshDownloads()
        try? await refreshSettingsData()
        try? await refreshReadingHome()
    }

    func reloadActiveContext(using connection: BookDockServer? = nil, includeDirectory: Bool = true,
                             refreshShelves: Bool = false) async throws {
        guard let server = connection ?? self.server, self.server === server, !viewingRecentlyDeleted else { return }
        let request = UUID()
        catalogRequest = request
        refreshing = true
        defer {
            if catalogRequest == request { refreshing = false }
        }
        let activeLib = activeLibrary
        let account = server.account
        let targetLibraryID = activeLib?.id ?? privateLibrary?.id
        let loadDirectory = includeDirectory || loadedDirectoryID != targetLibraryID
        func isCurrent() -> Bool {
            !Task.isCancelled && self.server === server && server.account == account && catalogRequest == request
                && !viewingRecentlyDeleted && activeLibrary?.id == activeLib?.id
                && (activeLibrary?.id ?? privateLibrary?.id) == targetLibraryID
        }

        let needsServerSearch = !currentQueryFilter.search.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        async let mirrorTask: [CatalogSyncEntry]? = {
            guard !needsServerSearch, let targetLibraryID else { return nil }
            do {
                return try await CatalogSync.shared.refresh(libraryID: targetLibraryID, server: server)
            } catch {
                if case ReaderServiceError.busy = error, let account {
                    return try? CatalogSync.shared.entries(for: targetLibraryID, account: account)
                }
                if await BookDockServer.isTransportFailure(error) { throw error }
                // Older instances and catalogs over the sync limit use pagination.
                return nil
            }
        }()

        async let categoriesTask: (all: [ServerCategory], visible: [ServerCategory])? = {
            guard loadDirectory, let targetLibraryID else { return nil }
            if activeLib == nil { return try await server.privateCatalogCategories(in: targetLibraryID) }
            let manager = activeLib?.relation == "owner" || activeLib?.relation == "admin"
            return (try await server.categories(in: targetLibraryID, showHidden: manager), [])
        }()

        async let tagsTask: (all: [ServerTag], visible: [ServerTag])? = {
            guard loadDirectory else { return nil }
            if let activeLib {
                let manager = activeLib.relation == "owner" || activeLib.relation == "admin"
                return (try await server.tags(in: activeLib.id, showHidden: manager), [])
            }
            return try await server.privateCatalogTags()
        }()

        async let shelvesTask: [ServerShelf]? = {
            guard refreshShelves else { return nil }
            return try? await server.shelves(showHidden: true)
        }()

        do {
            if let fetched = await shelvesTask, isCurrent() {
                shelves = fetched
                try reloadDeviceCatalog()
            }
            if loadDirectory {
                var complete = true
                do {
                    if let fetched = try await categoriesTask, isCurrent() { (categories, visiblePrivateCategories) = fetched }
                } catch {
                    guard isCurrent() else { return }
                    if (error as? ServerError)?.deniesAccess == true { (categories, visiblePrivateCategories) = ([], []) }
                    complete = false
                }
                do {
                    if let fetched = try await tagsTask, isCurrent() { (tags, visiblePrivateTags) = fetched }
                } catch {
                    guard isCurrent() else { return }
                    if (error as? ServerError)?.deniesAccess == true { (tags, visiblePrivateTags) = ([], []) }
                    complete = false
                }
                if isCurrent() { loadedDirectoryID = complete ? targetLibraryID : nil }
            }
            let entries = try await mirrorTask
            guard isCurrent() else { return }
            if let entries, let targetLibraryID,
               (activeLib != nil || loadedDirectoryID == targetLibraryID),
               currentQueryFilter.search.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                serverBooks = projectCatalogMirror(entries, libraryID: targetLibraryID, isPersonal: activeLib == nil)
                serverBookListing = .mirror
            } else {
                while isCurrent() {
                    let filter = currentQueryFilter
                    let books: [ServerBook]
                    if let activeLib {
                        books = try await server.books(in: activeLib, filter: filter)
                    } else {
                        books = try await server.books(filter: filter)
                    }
                    guard isCurrent() else { return }
                    guard currentQueryFilter == filter else { continue }
                    serverBooks = books
                    serverBookListing = .paginated(filter)
                    break
                }
            }
        } catch {
            if isCurrent() { throw error }
        }
    }

    func applyFilters(refreshVisibility: Bool = false) {
        guard server != nil, !viewingRecentlyDeleted, sourceFilter != .device,
              selectedShelf?.id.hasPrefix("device:") != true else { return }
        guard !refreshing, refreshVisibility || serverBookListing != .mirror
                || loadedDirectoryID != (activeLibrary?.id ?? privateLibrary?.id)
                || !currentQueryFilter.search.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return }
        filterTask?.cancel()
        filterTask = Task {
            do {
                try await reloadActiveContext(includeDirectory: refreshVisibility, refreshShelves: refreshVisibility)
            } catch where BookDockServer.isTransportFailure(error) {
                showToast(.warning, bookDockText("网络不可用，显示本地与已离线书籍"))
            } catch {
                showError(error)
            }
        }
    }

    func updateSharedLibraries(allShared: [ServerLibrary]?, joinedFallback: ServerLibrary) {
        if let allShared {
            sharedLibraries = allShared
        }
        if let index = sharedLibraries.firstIndex(where: { $0.id == joinedFallback.id }) {
            if !sharedLibraries[index].isJoined { sharedLibraries[index] = joinedFallback }
        } else {
            sharedLibraries.append(joinedFallback)
        }
        cacheLibraries(for: server?.account)
    }

    func switchLibrary(_ library: ServerLibrary?) {
        guard viewingRecentlyDeleted || activeLibrary?.id != library?.id else { return }
        filterTask?.cancel()
        serverBooks = []
        serverBookListing = .none
        loadedDirectoryID = nil
        categories = []
        tags = []
        visiblePrivateCategories = []
        visiblePrivateTags = []
        viewingRecentlyDeleted = false
        activeLibrary = library
        if library != nil { sourceFilter = .all }
        selectedShelf = nil
        selectedCategory = nil
        selectedTag = nil
        if library != nil && !BookSortField.catalogFields.contains(sortBy) {
            sortBy = .createdAt
            sortOrder = .desc
        }
        if let targetID = library?.id ?? privateLibrary?.id, let account = server?.account,
           let cached = try? CatalogSync.shared.entries(for: targetID, account: account) {
            serverBooks = projectCatalogMirror(cached, libraryID: targetID, isPersonal: library == nil)
            serverBookListing = .mirror
        }
        filterTask = Task {
            do {
                try await reloadActiveContext()
            } catch where BookDockServer.isTransportFailure(error) {
                showToast(.warning, bookDockText("网络不可用，显示本地与已离线书籍"))
            } catch {
                showError(error)
            }
        }
    }

    func openRecentlyDeleted() {
        filterTask?.cancel()
        catalogRequest = nil
        viewingRecentlyDeleted = true
        activeLibrary = nil
        selectedShelf = nil
        selectedCategory = nil
        selectedTag = nil
        if sourceFilter == .downloaded { sourceFilter = .all }
        Task {
            refreshing = true
            defer { refreshing = false }
            do {
                try await refreshRecentlyDeleted()
            } catch where BookDockServer.isTransportFailure(error) {
                showToast(.warning, bookDockText("网络不可用，显示本地与已离线书籍"))
            } catch {
                showError(error)
            }
        }
    }

    func clearAllFilters() {
        let changedLibrary = activeLibrary != nil || viewingRecentlyDeleted
        if changedLibrary {
            filterTask?.cancel()
            serverBooks = []
            serverBookListing = .none
            loadedDirectoryID = nil
            categories = []
            tags = []
            visiblePrivateCategories = []
            visiblePrivateTags = []
        }
        viewingRecentlyDeleted = false
        activeLibrary = nil
        selectedShelf = nil
        selectedCategory = nil
        selectedTag = nil
        sourceFilter = .all
        formatFilter = nil
        readStatusFilter = nil
        authorFilter = nil
        seriesFilter = nil
        searchText = ""
        guard changedLibrary else {
            applyFilters()
            return
        }
        filterTask = Task {
            try? await reloadActiveContext()
        }
    }

    func openBook(_ item: LibraryBookItem) {
        openBook(item, archiveMark: nil)
    }

    func openBook(_ item: LibraryBookItem, archiveMark: ArchiveMarkItem?) {
        cancelReaderOpen()
        switch item {
        case .device(let book, _):
            guard let fresh = try? DeviceLibrary.book(book.id), fresh.deletedAt == nil, fresh.catalogRemoved != true else { return }
            let anchor: String? = archiveMark.flatMap { mark in
                if let cfi = mark.navigation(in: fresh.content.revisionID) { return cfi }
                let chapters = (try? LocalPublicationReader.archiveChapters(for: fresh)) ?? []
                return mark.chapterAnchor(in: chapters)
            }
            if archiveMark != nil && anchor == nil { alertMessage = bookDockText("此位置已不可用。"); return }
            open(ReadingPublication(
                title: fresh.title,
                author: fresh.displayAuthor,
                input: fresh.activePublicationDirectory.appendingPathComponent("book.epub"),
                content: fresh.content,
                format: fresh.format,
                startAnchor: anchor
            ))
        case .server(let book, _):
            guard let server, let remoteStore else { return }
            openingBookTitle = book.title
            readerOpenTask = Task {
                defer {
                    if !Task.isCancelled {
                        openingBookTitle = nil
                        readerOpenTask = nil
                    }
                }
                do {
                    var pub = try await remoteStore.open(book, from: server)
                    var presented = false
                    defer {
                        if !presented, let directory = pub.temporaryDirectory {
                            try? FileManager.default.removeItem(at: directory)
                        }
                    }
                    try Task.checkCancellation()
                    guard self.server === server else { throw CancellationError() }
                    pub.startAnchor = archiveMark?.navigation(in: pub.content.revisionID)
                    if archiveMark != nil && pub.startAnchor == nil { throw ReaderServiceError.unavailable }
                    self.open(pub)
                    presented = true
                } catch {
                    if !Task.isCancelled && self.server === server && !(error is CancellationError) {
                        showError(error)
                    }
                }
            }
        }
    }

    private func scheduleTopRecentPrefetch(using connection: BookDockServer) {
        guard server === connection, let remoteStore,
              let topRecent = serverRecentBooks.first(where: { $0.readable && $0.readStatus == .reading }) ?? serverRecentBooks.first(where: \.readable) else {
            return
        }
        readerPrefetchTask?.cancel()
        readerPrefetchTask = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(400))
            guard let self, !Task.isCancelled, self.server === connection, self.publication == nil else { return }
            await remoteStore.prefetchOpening(topRecent, from: connection)
        }
    }

    private func cancelReaderOpen() {
        readerOpenTask?.cancel()
        readerOpenTask = nil
        openingBookTitle = nil
    }

    func dismissReader() {
        cancelReaderOpen()
        publication = nil
    }

    func downloadBook(_ book: ServerBook) {
        guard let server, let remoteStore else { return }
        Task {
            await runBusy {
                try await remoteStore.download(book, from: server)
                try self.refreshDownloads()
                try await self.refreshCachedServerBooks()
                self.showToast(.success, bookDockText("《\(book.title)》已离线缓存"))
            }
        }
    }

    func removeDownload(_ book: ServerBook) {
        clearCachedBooks([book])
    }

    func clearCachedBooks(_ books: [ServerBook]) {
        guard let remoteStore else { return }
        Task {
            await runBusy {
                for book in books {
                    guard self.remoteStore === remoteStore else { return }
                    try await remoteStore.removeDownload(book.id)
                }
                guard self.remoteStore === remoteStore else { return }
                self.server?.discardPublicationEntries()
                try self.refreshDownloads()
                try await self.refreshCachedServerBooks()
            }
        }
    }

    func importDeviceFile(_ file: URL) {
        Task {
            await runBusy {
                let pub = try await DevicePublicationImport.importFile(file, normalizeTitle: self.normalizeTitle)
                try self.finishIncomingFile(file)
                self.reloadDeviceBooks()
                self.open(pub)
            }
        }
    }

    func uploadFileToServer(_ file: URL, allowCorresponding: Bool = false) {
        guard let connection = server else { return }
        Task {
            await runBusy {
                try await self.performUpload(file, to: connection, allowCorresponding: allowCorresponding)
            }
        }
    }

    func receiveExternalBook(_ url: URL) async {
        do {
            _ = try await Task.detached(priority: .userInitiated) { try IncomingBookImport.receive(url) }.value
            try reloadIncomingBooks()
        } catch { showError(error) }
    }

    func reloadIncomingBooks() throws { incomingBooks = try IncomingBookImport.list() }

    func importIncomingBook(_ incoming: IncomingBookImport, to destination: BookImportDestination) {
        importBook(incoming.file, to: destination)
    }

    func importBook(_ file: URL, to destination: BookImportDestination) {
        switch destination {
        case .device: importDeviceFile(file)
        case .server:
            let connection = server
            Task {
                await runBusy {
                    let staged: URL
                    if self.incomingBooks.contains(where: { $0.file == file }) {
                        staged = file
                    } else {
                        staged = try await Task.detached(priority: .userInitiated) { try IncomingBookImport.receive(file) }.value
                        try self.reloadIncomingBooks()
                    }
                    guard let connection, self.server === connection, self.allowsServerUpload else {
                        throw ServerError.status(403)
                    }
                    try await self.performUpload(staged, to: connection, allowCorresponding: false)
                }
            }
        }
    }

    func discardIncomingBook(_ incoming: IncomingBookImport) throws {
        try incoming.remove()
        try reloadIncomingBooks()
    }

    private func finishIncomingFile(_ file: URL) throws {
        if let incoming = incomingBooks.first(where: { $0.file == file }) { try discardIncomingBook(incoming) }
    }

    private func refreshDeviceTrash() throws {
        recentlyDeleted = recentlyDeleted.filter { !$0.isDevice }
            + (try DeviceLibrary.maintainTrash()).map { .device($0, readStatus: .idle) }
    }

    func refreshRecentlyDeleted() async throws {
        try refreshDeviceTrash()
        guard let connection = server else { return }
        let deleted: [ServerBook]
        do { deleted = try await connection.books(trash: true) }
        catch let error as ServerError where error.code == "TRASH_DISABLED" {
            if server === connection { recentlyDeleted = recentlyDeleted.filter(\.isDevice) }
            return
        }
        catch where BookDockServer.isTransportFailure(error) { return }
        guard server === connection else { return }
        recentlyDeleted = recentlyDeleted.filter(\.isDevice) + deleted.map { .server($0, downloaded: false) }
    }

    func moveToTrash(_ item: LibraryBookItem, undoManager: UndoManager? = nil) async throws {
        switch item {
        case .device(let book, _):
            try DeviceLibrary.trash(book.id, retentionDays: trashAutoCleanDays)
            if let deletedAt = try DeviceLibrary.book(book.id).deletedAt {
                undoManager?.registerUndo(withTarget: self) { model in
                    do {
                        try DeviceLibrary.restore(book.id, expectedDeletedAt: deletedAt)
                        model.reloadDeviceBooks()
                        try model.refreshDeviceTrash()
                    } catch { model.showError(error) }
                }
            }
            reloadDeviceBooks()
            try refreshDeviceTrash()
            return
        case .server(let book, _):
            guard let connection = server, activeLibrary == nil else { throw ServerError.status(403) }
            let receipt = try await connection.moveToTrash(book.id)
            guard server === connection else { return }
            if let receipt {
                undoManager?.registerUndo(withTarget: self) { model in
                    Task { @MainActor in
                        guard model.server === connection else { return }
                        do {
                            try await connection.undoCatalogMutation(receipt)
                            try await model.reloadActiveContext(using: connection)
                            try await model.refreshRecentlyDeleted()
                        } catch { model.showError(error) }
                    }
                }
            }
            try await remoteStore?.removeDownload(book.id)
            try refreshDownloads()
            try await refreshCachedServerBooks()
            serverBooks.removeAll { $0.id == book.id }
            serverRecentBooks.removeAll { $0.id == book.id }
        }
        try await refreshRecentlyDeleted()
    }

    func restoreFromTrash(_ item: LibraryBookItem) async throws {
        switch item {
        case .device(let book, _):
            try DeviceLibrary.restore(book.id, expectedDeletedAt: book.deletedAt)
            reloadDeviceBooks()
            try refreshDeviceTrash()
            return
        case .server(let book, _):
            guard let connection = server else { throw ServerError.status(401) }
            try await connection.restoreBook(book.id)
            guard server === connection else { return }
            try await reloadActiveContext(using: connection)
        }
        try await refreshRecentlyDeleted()
    }

    func permanentlyDeleteFromTrash(_ item: LibraryBookItem) async throws {
        switch item {
        case .device(let book, _):
            try DeviceLibrary.purge(book.id, expectedDeletedAt: book.deletedAt)
            try refreshDeviceTrash()
            return
        case .server(let book, _):
            guard let connection = server, let deletedAt = book.deletedAt else { throw ServerError.status(403) }
            try await connection.permanentlyDeleteBook(book.id, deletedAt: deletedAt)
            guard server === connection else { return }
            try await remoteStore?.removeDownload(book.id)
            try refreshDownloads()
            try await refreshCachedServerBooks()
        }
        try await refreshRecentlyDeleted()
    }

    func editDeviceBookMetadata(_ id: UUID, title: String, authors: [String]) throws {
        try DeviceLibrary.editMetadata(id, title: title, authors: authors)
        reloadDeviceBooks()
    }

    func confirmCorrespondingUpload(_ upload: CorrespondingUpload) {
        guard server === upload.connection else { alertMessage = ServerError.status(403).localizedDescription; return }
        uploadFileToServer(upload.file, allowCorresponding: true)
    }

    func flushPendingSync(retryOrdersNow: Bool = false) async {
        guard let server else { return }
        ReadingOrderSync.shared.resume(on: server, immediately: retryOrdersNow)
        guard let remoteStore else { return }
        let prior = remoteStore.automaticReceiptCount
        try? await remoteStore.flush(using: server)
        if self.server === server, remoteStore.automaticReceiptCount != prior {
            await refreshArchive()
        }
    }

    func synchronize() async throws -> RemoteReadingStore.SyncStatus {
        guard let connection = server, let remoteStore else { throw ServerError.status(401) }
        try await remoteStore.flush(using: connection)
        guard server === connection else { throw CancellationError() }
        try await refreshAll()
        guard server === connection else { throw CancellationError() }
        return try remoteStore.syncStatus()
    }

    func readingSyncStatus() throws -> RemoteReadingStore.SyncStatus? {
        try remoteStore?.syncStatus()
    }

    func closeReader() {
        dismissReader()
        if let temporaryDirectory {
            try? FileManager.default.removeItem(at: temporaryDirectory)
        }
        temporaryDirectory = nil
        reloadDeviceBooks()
        if server != nil {
            try? refreshDownloads()
            Task {
                try? await refreshCachedServerBooks()
                try? await refreshReadingHome()
            }
        }
    }

    private func open(_ book: ReadingPublication) {
        temporaryDirectory = book.temporaryDirectory
        publication = book
    }

    private func performUpload(_ file: URL, to connection: BookDockServer, allowCorresponding: Bool) async throws {
        guard server === connection else { throw CancellationError() }
        let result = try await connection.upload(file, allowCorresponding: allowCorresponding)
        guard server === connection else { return }
        if let matching = result.corresponding {
            correspondingUpload = CorrespondingUpload(connection: connection, file: file, title: matching.title)
            return
        }
        try finishIncomingFile(file)
        try await reloadActiveContext(using: connection)
        if result.duplicated {
            showToast(.info, bookDockText("服务器已有相同文件：\(result.data.title)"))
        } else {
            showToast(.success, bookDockText("已上传《\(result.data.title)》"))
        }
    }

    private struct CachedLibraries: Codable {
        let privateLibrary: ServerLibrary?
        let sharedLibraries: [ServerLibrary]
    }

    private func librariesCacheKey(for account: ServerAccount?) -> String? {
        guard let account else { return nil }
        return "bookdock.libraries." + ReadingContent.hash([account.instance.absoluteString, account.id])
    }

    private func cacheLibraries(for account: ServerAccount?) {
        if let key = librariesCacheKey(for: account),
           let data = try? JSONEncoder().encode(CachedLibraries(privateLibrary: privateLibrary, sharedLibraries: sharedLibraries)) {
            UserDefaults.standard.set(data, forKey: key)
        }
    }

    private func restoreArchiveSnapshot(for account: ServerAccount) {
        guard let snapshot = ArchiveSnapshotCache.shared.load(for: account) else {
            archiveHasSnapshot = false
            return
        }
        serverRecentBooks = snapshot.recentBooks
        serverReadingSummary = snapshot.readingSummary
        serverArchiveBooks = snapshot.archiveBooks
        archiveRemoteDaily = snapshot.remoteDaily
        archiveDailyWeek = snapshot.dailyWeek
        archiveHasSnapshot = true
        try? refreshReadingSummary()
        let weekRange = Self.currentWeekRange()
        let localDaily = localDailyReading(from: weekRange.from, to: weekRange.to)
        if archiveDailyWeek == weekRange.from,
           let merged = try? deviceCatalog.mergeDailyReading(remote: archiveRemoteDaily, device: localDaily) {
            recentDailyReading = merged
        } else {
            recentDailyReading = localDaily
        }
    }

    private func persistArchiveSnapshot(for account: ServerAccount?) {
        guard let account else { return }
        let snapshot = ArchiveHomeSnapshot(
            recentBooks: serverRecentBooks,
            readingSummary: serverReadingSummary,
            archiveBooks: serverArchiveBooks,
            remoteDaily: archiveRemoteDaily,
            dailyWeek: archiveDailyWeek
        )
        ArchiveSnapshotCache.shared.save(snapshot, for: account)
    }

    private func activate(_ connection: BookDockServer) throws {
        guard let account = connection.account else { throw ServerError.status(401) }
        if let previous = server, previous !== connection {
            if let previousAccount = previous.account {
                try? ReaderAI.shared.clearPersonalConnections(for: previousAccount)
                DeviceTTSStore.shared.clearPersonalServices(for: previousAccount)
                MetadataSecrets.clear(scope: MetadataSecrets.accountScope(previousAccount))
            }
            resetAccountState()
        }
        remoteStore?.stop()
        filterTask?.cancel()
        catalogRequest = nil
        serverBookListing = .none
        loadedDirectoryID = nil
        let readingStore = RemoteReadingStore(account: account)
        readingStore.onUserNotesRejected = { [weak self] count in
            self?.showToast(
                .warning,
                String(format: bookDockText("有 %lld 条离线笔记因书籍版本或权限变更未能同步"), Int64(count))
            )
        }
        remoteStore = readingStore
        server = connection
        if let key = serverSettingsKey, let data = UserDefaults.standard.data(forKey: key) {
            serverPreferences = try? JSONDecoder().decode(BookDockServer.Preferences.self, from: data)
        } else {
            serverPreferences = nil
        }
        if let info = connection.accountInfo, info.id == account.id {
            activeAccount = info
        } else if let key = accountProfileCacheKey, let data = UserDefaults.standard.data(forKey: key),
                  let cached = try? JSONDecoder().decode(BookDockServer.Account.self, from: data),
                  cached.id == account.id {
            activeAccount = cached
        } else {
            activeAccount = nil
        }
        if let cacheKey = librariesCacheKey(for: account),
           let data = UserDefaults.standard.data(forKey: cacheKey),
           let cached = try? JSONDecoder().decode(CachedLibraries.self, from: data) {
            privateLibrary = cached.privateLibrary
            sharedLibraries = cached.sharedLibraries
            if activeLibrary == nil, let privateID = cached.privateLibrary?.id,
               let entries = try? CatalogSync.shared.entries(for: privateID, account: account) {
                serverBooks = projectCatalogMirror(entries, libraryID: privateID, isPersonal: true)
                serverBookListing = .mirror
            }
        }
        restoreArchiveSnapshot(for: account)
        try refreshDownloads()
        Task { try? await refreshCachedServerBooks() }
    }

    private func refreshDownloads() throws {
        downloadedBooks = try remoteStore?.downloads() ?? []
    }

    func refreshCachedServerBooks() async throws {
        guard let remoteStore else { return }
        let books = try await remoteStore.cachedBooks()
        guard self.remoteStore === remoteStore else { return }
        cachedServerBooks = books
    }

    private func runBusy(_ operation: @escaping () async throws -> Void) async {
        guard !busy else { return }
        busy = true
        defer { busy = false }
        do { try await operation() }
        catch { alertMessage = BookDockServer.userFacingMessage(for: error) }
    }
}

private protocol DirectoryEntry {
    var id: String { get }
    var name: String { get }
    var bookCount: Int { get }
    var createdAt: Int? { get }
    var updatedAt: Int? { get }
    var pinned: Bool { get }
}

extension ServerShelf: DirectoryEntry {}
extension ServerCategory: DirectoryEntry {}
extension ServerTag: DirectoryEntry {}

#if DEBUG
extension AppModel {
    static func previewRecentlyDeleted() -> AppModel {
        let model = preview(empty: true)
        let now = Int(Date().timeIntervalSince1970 * 1_000)
        let day = 86_400_000
        let samples = [
            DeviceBook(id: UUID(), title: "山间笔记", fileName: "山间笔记.epub", format: "epub",
                       deletedAt: now - 2 * day, trashExpiresAt: now + 5 * day, size: 2_500_000),
            DeviceBook(id: UUID(), title: "深夜书店", fileName: "深夜书店.txt", format: "txt",
                       deletedAt: now - 5 * day, trashExpiresAt: now + day, size: 80_000),
            DeviceBook(id: UUID(), title: "旧城散文", fileName: "旧城散文.epub", format: "epub",
                       deletedAt: now - 18 * day, size: 1_920_000),
        ]
        model.viewingRecentlyDeleted = true
        model.recentlyDeleted = samples.map { .device($0, readStatus: .idle) }
        return model
    }

    static func preview(empty: Bool = false) -> AppModel {
        let model = AppModel()
        model.isRestoringSession = false
        if empty { return model }

        let books: [ServerBook] = [
            ServerBook(
                id: "prev-1",
                title: "三体",
                format: "epub",
                revisionId: "rev-1",
                size: 2_400_000,
                readStatus: .reading,
                author: "刘慈欣",
                coverPaletteId: "slate",
                progress: 0.42
            ),
            ServerBook(
                id: "prev-2",
                title: "Designing Data-Intensive Applications",
                format: "epub",
                revisionId: "rev-2",
                size: 5_100_000,
                readStatus: .reading,
                author: "Martin Kleppmann",
                coverPaletteId: "sage",
                progress: 0.68
            ),
            ServerBook(
                id: "prev-3",
                title: "置身事内：中国政府与经济发展",
                format: "epub",
                revisionId: "rev-3",
                size: 1_200_000,
                readStatus: .finished,
                author: "兰小欢",
                coverPaletteId: "amber",
                progress: 1.0
            ),
            ServerBook(
                id: "prev-4",
                title: "长安的荔枝",
                format: "txt",
                revisionId: "rev-4",
                size: 480_000,
                readStatus: .wishlist,
                author: "马伯庸",
                coverPaletteId: "rose",
                progress: nil
            ),
        ]

        model.serverBooks = books
        model.downloadedBooks = [books[0], books[2]]
        model.cachedServerBooks = [
            .init(book: books[0], bytes: Int64(1024 * 1024), isComplete: true),
            .init(book: books[1], bytes: Int64(128 * 1024), isComplete: false),
            .init(book: books[2], bytes: Int64(2 * 1024 * 1024), isComplete: true),
        ]
        model.sharedLibraries = [
            ServerLibrary(id: "lib-1", name: "技术共读库", type: "shared", workCount: 38),
            ServerLibrary(id: "lib-2", name: "科幻书友会", type: "shared", workCount: 124),
        ]
        model.shelves = [
            ServerShelf(id: "shelf-1", name: "近期精读", pinned: true, bookCount: 6),
            ServerShelf(id: "shelf-2", name: "工具参考", pinned: false, bookCount: 14),
        ]
        model.categories = [
            ServerCategory(id: "cat-1", path: ["小说"], name: "小说", parentId: nil, bookCount: 12, subtreeBookCount: 28),
            ServerCategory(id: "cat-2", path: ["小说", "科幻"], name: "科幻", parentId: "cat-1", bookCount: 16, subtreeBookCount: 16),
            ServerCategory(id: "cat-3", path: ["计算机"], name: "计算机", parentId: nil, bookCount: 19, subtreeBookCount: 19),
        ]
        model.tags = [
            ServerTag(id: "tag-1", name: "待整理", bookCount: 5),
            ServerTag(id: "tag-2", name: "经典重读", bookCount: 9),
        ]
        model.searchHistory = ["三体", "刘慈欣", "Designing Data-Intensive"]
        let nowMs = Int(Date().timeIntervalSince1970 * 1000)
        model.serverRecentBooks = [books[0], books[1]]
        model.readingSummary = BookDockServer.ReadingSummary(
            totalSeconds: 117_000,
            todaySeconds: 2_700,
            totalBooks: 12,
            totalDays: 48,
            currentStreak: 6,
            longestStreak: 14,
            weekSeconds: 19_200,
            prevWeekSeconds: 15_000,
            totalWordsRead: 642_000
        )
        let weekStart = AppModel.currentWeekRange().start
        let sampleWeekDurations = [2_400, 3_600, 1_500, 4_800, 2_700, 0, 0]
        model.recentDailyReading = sampleWeekDurations.enumerated().map { idx, sec in
            BookDockServer.ReadingDailyItem(
                date: AppModel.dayString(daysOffset: idx, from: weekStart),
                durationSeconds: sec
            )
        }
        model.serverArchiveBooks = [
            BookDockServer.ServerArchiveBook(
                bookVersionId: "prev-1",
                title: "三体",
                author: "刘慈欣",
                coverKey: nil,
                coverPaletteId: "slate",
                coverPaletteKey: "prev-1",
                imported: false,
                format: "epub",
                readStatus: .reading,
                highlights: 12,
                bookmarks: 3,
                ideas: 4,
                reviews: 0,
                total: 19,
                durationSeconds: 11_520,
                readingDays: 5,
                progress: 42,
                lastRecordAt: nowMs - 3_600_000
            ),
            BookDockServer.ServerArchiveBook(
                bookVersionId: "prev-2",
                title: "Designing Data-Intensive Applications",
                author: "Martin Kleppmann",
                coverKey: nil,
                coverPaletteId: "sage",
                coverPaletteKey: "prev-2",
                imported: false,
                format: "epub",
                readStatus: .reading,
                highlights: 26,
                bookmarks: 5,
                ideas: 9,
                reviews: 0,
                total: 40,
                durationSeconds: 28_800,
                readingDays: 14,
                progress: 68,
                lastRecordAt: nowMs - 86_400_000
            ),
            BookDockServer.ServerArchiveBook(
                bookVersionId: "prev-3",
                title: "置身事内：中国政府与经济发展",
                author: "兰小欢",
                coverKey: nil,
                coverPaletteId: "amber",
                coverPaletteKey: "prev-3",
                imported: false,
                format: "epub",
                readStatus: .finished,
                highlights: 18,
                bookmarks: 2,
                ideas: 6,
                reviews: 0,
                total: 26,
                durationSeconds: 19_800,
                readingDays: 8,
                progress: 100,
                lastRecordAt: nowMs - 86_400_000 * 4
            ),
        ]
        return model
    }
}
#endif

extension AppModel {
    var canManageClassification: Bool {
        guard let activeLibrary else { return true }
        return activeLibrary.relation == "owner" || activeLibrary.relation == "admin"
    }

    var directoryManagementScope: DirectoryManagementScope {
        .init(connection: server, account: server?.account, libraryID: activeLibrary?.id ?? privateLibrary?.id, source: sourceFilter)
    }

    var createShelfOnDevice: Bool { !isConnected || sourceFilter == .device }

    private func checkDirectoryScope(_ scope: DirectoryManagementScope) throws {
        guard server === scope.connection, server?.account == scope.account,
              (activeLibrary?.id ?? privateLibrary?.id) == scope.libraryID, sourceFilter == scope.source,
              !viewingRecentlyDeleted else { throw CancellationError() }
    }

    private func allDeviceDirectoryRows() throws -> DeviceCatalogStore.Projection {
        try deviceCatalog.project(deviceCatalogSnapshot, books: deviceBooks, accountShelves: accountCatalogShelves, showHidden: true)
    }

    func directoryManagementRows(_ kind: DirectoryKind) throws -> [DirectoryRow] {
        let device = usesDeviceDirectory ? try allDeviceDirectoryRows() : .init()
        switch kind {
        case .shelf: return directoryShelves(device: device, includeHidden: true).map(DirectoryRow.shelf)
        case .category: return directoryCategories(device: device, includeHidden: true).map(DirectoryRow.category)
        case .tag: return directoryTags(device: device, includeHidden: true).map(DirectoryRow.tag)
        }
    }

    func directoryOrderGroups(_ kind: DirectoryKind) throws -> [DirectoryOrderGroup] {
        let device = usesDeviceDirectory ? try allDeviceDirectoryRows() : .init()
        let local: [DirectoryRow]
        let remote: [DirectoryRow]
        switch kind {
        case .shelf:
            local = device.shelves.filter { $0.id.hasPrefix("device:") }.map(DirectoryRow.shelf)
            remote = shelves.map(DirectoryRow.shelf)
        case .category:
            local = device.categories.map(DirectoryRow.category)
            remote = usesServerDirectory ? categories.map(DirectoryRow.category) : []
        case .tag:
            local = device.tags.map(DirectoryRow.tag)
            remote = usesServerDirectory ? tags.map(DirectoryRow.tag) : []
        }
        var groups: [DirectoryOrderGroup] = []
        for (onDevice, rows) in [(false, remote), (true, local)] where !rows.isEmpty {
            let source = local.isEmpty || remote.isEmpty ? nil : bookDockText(onDevice ? "本机" : "实例")
            for root in [nil] + rows.filter({ $0.parent == nil && $0.kind == .category }).map(Optional.some) {
                let siblings = rows.filter { row in
                    row.parent.map { Data($0.utf8) } == root?.id
                }
                for pinned in [true, false] {
                    let group = siblings.filter { $0.pinned == pinned }
                    guard !group.isEmpty else { continue }
                    let title = [source, root?.name, pinned ? bookDockText("置顶") : nil].compactMap { $0 }.joined(separator: " · ")
                    groups.append(.init(title: title.isEmpty ? nil : title, onDevice: onDevice, rows: group))
                }
            }
        }
        return groups
    }

    func saveDirectoryOrder(_ kind: DirectoryKind, groups: [DirectoryOrderGroup], scope: DirectoryManagementScope) async throws {
        try checkDirectoryScope(scope)
        guard kind == .shelf ? activeLibrary == nil : canManageClassification else { throw ServerError.status(403) }
        let local = groups.filter(\.onDevice).flatMap(\.rows).map(\.key)
        let remote = groups.filter { !$0.onDevice }.flatMap(\.rows).map(\.key)
        if !local.isEmpty {
            try deviceCatalog.reorderDirectory(kind, ids: local)
            try reloadDeviceCatalog()
            setDirectorySort(.init(mode: .manual), kind: kind)
        }
        if !remote.isEmpty, let connection = scope.connection {
            do {
                try await connection.reorderDirectory(kind, keys: remote, libraryID: scope.libraryID)
            } catch {
                if !local.isEmpty {
                    throw DirectoryManagementError(message: bookDockText("本机已保存，实例操作失败：\(error.localizedDescription)"))
                }
                throw error
            }
            try checkDirectoryScope(scope)
            if kind == .shelf {
                let byID = Dictionary(uniqueKeysWithValues: shelves.map { ($0.id, $0) })
                shelves = remote.compactMap { byID[$0] } + shelves.filter { !remote.contains($0.id) }
            }
            setDirectorySort(.init(mode: .manual), kind: kind)
            try await refreshDirectoryManagement(scope)
        }
    }

    func changeDirectoryRows(_ rows: [DirectoryRow], change: DirectoryValueChange, scope: DirectoryManagementScope) async throws {
        try checkDirectoryScope(scope)
        let local = usesDeviceDirectory && rows.contains(where: { $0.kind != .shelf }) ? try allDeviceDirectoryRows() : .init()
        let deviceCategories = Set(local.categories.map { Data($0.id.utf8) })
        let deviceTags = Set(local.tags.map { Data($0.name.utf8) })
        let accountCategories = Set(categories.map { Data($0.id.utf8) })
        let accountTags = Set(tags.map { Data($0.name.utf8) })
        var remoteChanged = false
        var localChanged = false
        var errors: [String] = []
        let orderedRows: [DirectoryRow]
        if case .clear = change {
            orderedRows = rows.filter { $0.parent != nil } + rows.filter { $0.parent == nil }
        } else {
            orderedRows = rows
        }

        for row in orderedRows {
            try checkDirectoryScope(scope)
            var deviceWritten = false
            do {
                if case .shelf(let shelf) = row {
                    guard activeLibrary == nil else { throw ServerError.status(403) }
                    switch change {
                    case .edit(let name, _): try await renameShelf(shelf, to: name)
                    case .pin(let value): try await updateShelfVisibility(shelf, pinned: value)
                    case .hide(let value): try await updateShelfVisibility(shelf, hidden: value)
                    case .clear: try await deleteShelf(shelf)
                    }
                    continue
                }
                guard canManageClassification else { throw ServerError.status(403) }
                let value: ServiceJSON
                let onDevice: Bool
                let onServer: Bool
                switch row {
                case .category(let category):
                    value = .array(category.path.map(ServiceJSON.string))
                    onDevice = deviceCategories.contains(row.id)
                    onServer = usesServerDirectory && accountCategories.contains(row.id)
                case .tag:
                    value = .string(row.name)
                    onDevice = deviceTags.contains(row.id)
                    onServer = usesServerDirectory && accountTags.contains(row.id)
                case .shelf: continue
                }
                guard onDevice || onServer else { throw ServerError.status(404) }
                if onDevice {
                    try deviceCatalog.updateValue(kind: row.kind, value: value, change: change)
                    deviceWritten = true
                    localChanged = true
                }
                if onServer, let connection = scope.connection, let libraryID = scope.libraryID {
                    try await connection.changeDirectoryValue(row, change: change, libraryID: libraryID)
                    remoteChanged = true
                }
            } catch {
                let message = deviceWritten ? bookDockText("本机已保存，实例操作失败：\(error.localizedDescription)") : error.localizedDescription
                errors.append("\(row.title) · \(message)")
            }
        }
        try checkDirectoryScope(scope)
        if localChanged { try reloadDeviceCatalog() }
        if remoteChanged {
            do { try await refreshDirectoryManagement(scope) }
            catch { errors.append(error.localizedDescription) }
        } else if localChanged {
            reconcileDirectorySelection()
            applyFilters()
        }
        if !errors.isEmpty {
            throw DirectoryManagementError(message: errors.joined(separator: "\n"))
        }
    }

    private func refreshDirectoryManagement(_ scope: DirectoryManagementScope) async throws {
        try checkDirectoryScope(scope)
        filterTask?.cancel()
        do {
            try await reloadActiveContext(using: scope.connection, refreshShelves: true)
        } catch {
            try checkDirectoryScope(scope)
            throw DirectoryManagementError(message: bookDockText("已保存，刷新目录失败：\(error.localizedDescription)"))
        }
        try checkDirectoryScope(scope)
        reconcileDirectorySelection()
        applyFilters()
        if scope.libraryID != nil, loadedDirectoryID != scope.libraryID {
            throw DirectoryManagementError(message: bookDockText("已保存，暂时无法刷新目录。"))
        }
    }

    private func reconcileDirectorySelection() {
        if let selectedCategory, !selectedCategory.path.isEmpty {
            self.selectedCategory = directoryCategories.first { Data($0.id.utf8) == Data(selectedCategory.id.utf8) }
        }
        if let selectedTag {
            self.selectedTag = directoryTags.first { Data($0.name.utf8) == Data(selectedTag.name.utf8) }
        }
        if let selectedShelf { self.selectedShelf = directoryShelves.first { $0.id == selectedShelf.id } }
    }

    func setShowsHiddenBooks(_ visible: Bool) throws {
        try reloadDeviceCatalog(showHidden: visible)
        showsHiddenBooks = visible
        if !visible {
            if let selectedShelf, !directoryShelves.contains(where: { $0.id == selectedShelf.id }) { self.selectedShelf = nil }
            if let selectedCategory, !selectedCategory.path.isEmpty,
               !directoryCategories.contains(where: { $0.path == selectedCategory.path }) { self.selectedCategory = nil }
            if let selectedTag, !directoryTags.contains(where: { $0.name == selectedTag.name }) { self.selectedTag = nil }
        }
        applyFilters(refreshVisibility: true)
    }

    func updateBookVisibility(_ item: LibraryBookItem, pinned: Bool? = nil, hidden: Bool? = nil) async throws {
        guard pinned != nil || hidden != nil else { return }
        if let book = item.deviceBook {
            try DeviceLibrary.updateVisibility(book.id, pinned: pinned, hidden: hidden)
            reloadDeviceBooks()
        } else if let book = item.serverBook, let server, book.sharedLibraryId == nil {
            let updated = try await server.updateBookVisibility(book.id, pinned: pinned, hidden: hidden)
            guard self.server === server else { return }
            replaceServerBook(updated)
            applyFilters()
        } else { throw ServerError.status(403) }
    }

    func updateShelfVisibility(_ shelf: ServerShelf, pinned: Bool? = nil, hidden: Bool? = nil) async throws {
        guard pinned != nil || hidden != nil else { return }
        if shelf.id.hasPrefix("device:") {
            try deviceCatalog.updateShelfVisibility(shelf.id, pinned: pinned, hidden: hidden)
        } else {
            guard let server else { throw ServerError.status(401) }
            let updated = try await server.updateShelfVisibility(shelf.id, pinned: pinned, hidden: hidden)
            guard self.server === server else { return }
            let reloaded = try await server.shelves(showHidden: true)
            guard self.server === server else { return }
            shelves = reloaded
            if selectedShelf?.id == shelf.id { selectedShelf = updated }
        }
        if !showsHiddenBooks && hidden == true && selectedShelf?.id == shelf.id { selectedShelf = nil }
        try reloadDeviceCatalog()
        applyFilters()
    }

    func organizeSelection(_ items: [LibraryBookItem], shelf: FieldUpdate<String?>,
                           category: FieldUpdate<[String]?>, addTags: [String], removeTags: [String]) async -> CatalogCommands.BatchReceipt {
        var fields: [String: ServiceJSON] = ["addTags": .array(addTags.map(ServiceJSON.string)),
                                                   "removeTags": .array(removeTags.map(ServiceJSON.string))]
        if case .set(let id) = shelf { fields["shelfId"] = id.map(ServiceJSON.string) ?? .null }
        if case .set(let path) = category { fields["categoryPath"] = path.map { .array($0.map(ServiceJSON.string)) } ?? .null }
        let normalizedAdds = Set(addTags.map { $0.trimmingCharacters(in: .whitespacesAndNewlines).precomposedStringWithCanonicalMapping })
        let normalizedRemoves = Set(removeTags.map { $0.trimmingCharacters(in: .whitespacesAndNewlines).precomposedStringWithCanonicalMapping })
        guard normalizedAdds.isDisjoint(with: normalizedRemoves) else {
            return .init(issues: items.map { .init(id: $0.id, error: ReaderServiceError.invalidInput) })
        }
        let connection = server
        let result = await CatalogCommands.organize(items, server: connection, fields: fields) { book in
            var membership = try deviceCatalog.load().membership[book.id.uuidString] ?? DeviceCatalogMembership()
            if case .set(let id) = shelf {
                membership.shelfId = id.flatMap { $0.hasPrefix("device:") ? $0 : accountShelfKey($0) }
                if id != nil && membership.shelfId == nil { throw ReaderServiceError.invalidInput }
            }
            if case .set(let path) = category { membership.categoryPath = path }
            membership.tags.removeAll { normalizedRemoves.contains($0.precomposedStringWithCanonicalMapping) }
            membership.tags.append(contentsOf: normalizedAdds.sorted().filter { !membership.tags.contains($0) })
            try deviceCatalog.setMembership(membership, for: book, accountShelfIDs: Set(accountCatalogShelves.map(\.id)))
        }
        reloadDeviceBooks()
        if let connection, server === connection, (result.instance?.succeeded ?? 0) > 0 {
            do { try await reloadActiveContext(using: connection) }
            catch { applyFilters() }
        } else { applyFilters() }
        return result
    }

    func updateSelection(_ items: [LibraryBookItem], action: CatalogCommands.SelectionAction) async -> CatalogCommands.BatchReceipt {
        var result = CatalogCommands.BatchReceipt()
        guard activeLibrary == nil, viewingRecentlyDeleted == action.isTrashAction else {
            result.issues = items.map { .init(id: $0.id, error: ServerError.status(403)) }
            return result
        }
        if case .trash = action { return await deleteSelection(items) }
        let connection = server
        let account = connection?.account
        let visibility = action.visibility
        for item in items {
            guard let book = item.deviceBook else { continue }
            do {
                switch action {
                case .pin, .hide:
                    try DeviceLibrary.updateVisibility(book.id, pinned: visibility["pinned"], hidden: visibility["hidden"])
                case .readStatus(let status):
                    let current = try DeviceLibrary.book(book.id)
                    guard current.deletedAt == nil, current.catalogRemoved != true else { throw ReaderServiceError.unavailable }
                    _ = try DeviceReadingRecords(content: current.content).apply(.status(status))
                case .restore, .purge:
                    guard let deletedAt = book.deletedAt else { throw ReaderServiceError.unavailable }
                    if case .restore = action {
                        try DeviceLibrary.restore(book.id, expectedDeletedAt: deletedAt)
                    } else {
                        try DeviceLibrary.purge(book.id, expectedDeletedAt: deletedAt)
                    }
                case .trash: continue
                }
                result.succeeded.append(item.id)
            } catch {
                result.issues.append(.init(id: item.id, error: error))
            }
        }
        if !result.succeeded.isEmpty {
            reloadDeviceBooks()
            if action.isTrashAction { try? refreshDeviceTrash() }
        }

        let remote = items.filter { $0.serverBook?.sharedLibraryId == nil && $0.serverBook != nil }
        result.issues += items.filter { $0.serverBook?.sharedLibraryId != nil }
            .map { .init(id: $0.id, error: ServerError.status(403)) }
        guard !remote.isEmpty else { return result }
        guard let connection, let account else {
            result.issues += remote.map { .init(id: $0.id, error: ServerError.status(401)) }
            return result
        }
        func checkAccount() throws {
            guard server === connection, connection.account == account else { throw CancellationError() }
        }

        var remoteSucceeded: [String] = []
        if visibility.isEmpty {
            var trashByID: [String: Int] = [:]
            if action.isTrashAction {
                do {
                    let freshTrash = try await connection.books(trash: true)
                    try checkAccount()
                    trashByID = Dictionary(freshTrash.compactMap { book in book.deletedAt.map { (book.id, $0) } },
                                            uniquingKeysWith: max)
                } catch {
                    result.issues += remote.map { .init(id: $0.id, error: error) }
                    return result
                }
            }
            for item in remote {
                guard let book = item.serverBook else { continue }
                do {
                    try checkAccount()
                    switch action {
                    case .readStatus(let status):
                        let updated = try await connection.updateReadStatus(status, for: book.id)
                        if server === connection, connection.account == account { replaceServerBook(updated) }
                    case .restore, .purge:
                        guard let deletedAt = book.deletedAt, trashByID[book.id] == deletedAt else { throw ServerError.status(409) }
                        if case .restore = action {
                            try await connection.restoreBook(book.id)
                        } else {
                            try await connection.purgeBook(book.id, expectedDeletedAt: deletedAt)
                        }
                    case .pin, .hide, .trash: continue
                    }
                    remoteSucceeded.append(item.id)
                } catch {
                    result.issues.append(.init(id: item.id, error: error))
                }
            }
        } else {
            for start in stride(from: 0, to: remote.count, by: 2_000) {
                let part = remote[start..<min(start + 2_000, remote.count)]
                let books = part.compactMap(\.serverBook)
                do {
                    try checkAccount()
                    let receipt = try await connection.updateBookSelection(ids: books.map(\.id), fields: visibility)
                    if remote.count <= 2_000, result.succeeded.isEmpty { result.undo = receipt.undo }
                    let failed = Set(receipt.data.failedIds ?? [])
                    guard failed.count == receipt.data.failed, receipt.data.succeeded + failed.count == books.count,
                          failed.isSubset(of: Set(books.map(\.id))) else { throw ServerError.invalidResponse }
                    for item in part {
                        if let id = item.serverBook?.id, failed.contains(id) {
                            result.issues.append(.init(id: item.id, error: ReaderServiceError.unavailable))
                        } else {
                            remoteSucceeded.append(item.id)
                        }
                    }
                } catch {
                    result.issues += part.map { .init(id: $0.id, error: error) }
                }
            }
        }
        result.succeeded += remoteSucceeded
        if !remoteSucceeded.isEmpty, server === connection, connection.account == account {
            if action.isTrashAction {
                let updated = Set(remoteSucceeded)
                recentlyDeleted.removeAll { updated.contains($0.id) }
                if case .purge = action {
                    for item in remote where updated.contains(item.id) {
                        if let book = item.serverBook, server === connection { try? await remoteStore?.removeDownload(book.id) }
                    }
                    try? refreshDownloads()
                    try? await refreshCachedServerBooks()
                }
                try? await refreshRecentlyDeleted()
            } else if activeLibrary == nil, !viewingRecentlyDeleted {
                filterTask?.cancel()
                let refreshTaxonomy = visibility["hidden"] != nil
                do { try await reloadActiveContext(using: connection, includeDirectory: refreshTaxonomy, refreshShelves: refreshTaxonomy) }
                catch { applyFilters() }
            }
        }
        return result
    }

    func deleteSelection(_ items: [LibraryBookItem]) async -> CatalogCommands.BatchReceipt {
        var result = CatalogCommands.BatchReceipt()
        let connection = server
        let account = connection?.account
        let privateBooks = items.compactMap(\.serverBook).filter { $0.sharedLibraryId == nil }
        let ordinary = privateBooks.filter { $0.kind != "shared" }
        for item in items {
            guard let book = item.deviceBook, result.expectedDeletedAt[book.id] == nil else { continue }
            do {
                result.expectedDeletedAt[book.id] = try DeviceLibrary.trash(book.id, retentionDays: trashAutoCleanDays)
                result.succeeded.append(item.id)
            } catch { result.issues.append(.init(id: item.id, error: error)) }
        }
        for start in stride(from: 0, to: ordinary.count, by: 2_000) {
            let part = ordinary[start..<min(start + 2_000, ordinary.count)]
            do {
                guard let connection, let account, self.server === connection, connection.account == account else {
                    throw ServerError.status(401)
                }
                let response = try await connection.trashBooks(ids: part.map(\.id))
                if ordinary.count <= 2_000 { result.undo = response.undo }
                let failed = Set(response.data.failedIds ?? [])
                result.succeeded += part.filter { !failed.contains($0.id) }.map { "server:" + $0.id }
                result.issues += failed.sorted().map { .init(id: "server:" + $0, error: ReaderServiceError.unavailable) }
            } catch {
                result.issues += part.map { .init(id: "server:" + $0.id, error: error) }
            }
        }
        for book in privateBooks where book.kind == "shared" {
            do {
                guard let connection, let account, self.server === connection, connection.account == account else {
                    throw ServerError.status(401)
                }
                try await connection.bookLifecycle("DELETE", ["books", book.id])
                result.succeeded.append("server:" + book.id)
            } catch { result.issues.append(.init(id: "server:" + book.id, error: error)) }
        }
        result.issues += items.filter { $0.serverBook?.sharedLibraryId != nil }.map { .init(id: $0.id, error: ServerError.status(403)) }
        if self.server === connection, connection?.account == account {
            let removed = Set(result.succeeded)
            for book in privateBooks where removed.contains("server:" + book.id) {
                if server === connection { try? await remoteStore?.removeDownload(book.id) }
            }
            serverBooks.removeAll { removed.contains("server:" + $0.id) }
            serverRecentBooks.removeAll { removed.contains("server:" + $0.id) }
            try? refreshDownloads()
            try? await refreshCachedServerBooks()
        }
        reloadDeviceBooks()
        if self.server === connection, connection?.account == account {
            try? await refreshRecentlyDeleted()
        } else {
            try? refreshDeviceTrash()
        }
        return result
    }

    func registerBookSelectionUndo(_ receipt: CatalogCommands.BatchReceipt, undoManager: UndoManager?, deletion: Bool) {
        guard let undoManager, !receipt.expectedDeletedAt.isEmpty || receipt.undo != nil else { return }
        let connection = server
        let account = connection?.account
        let deviceRestores = receipt.expectedDeletedAt
        let serverUndo = receipt.undo
        undoManager.registerUndo(withTarget: self) { model in
            Task { @MainActor in
                do {
                    if !deviceRestores.isEmpty {
                        for (bookID, deletedAt) in deviceRestores {
                            try DeviceLibrary.restore(bookID, expectedDeletedAt: deletedAt)
                        }
                        model.reloadDeviceBooks()
                        try? model.refreshDeviceTrash()
                    }
                    if let serverUndo, let connection, model.server === connection, connection.account == account {
                        try await connection.undoCatalogMutation(serverUndo)
                        try await model.reloadActiveContext(using: connection)
                        try await model.refreshRecentlyDeleted()
                    }
                    model.showToast(.info, bookDockText(deletion ? "已撤销删除" : "已撤销操作"))
                } catch {
                    model.showError(error)
                }
            }
        }
    }

    func migrateDeviceBook(_ id: UUID, removeDeviceCopy: Bool = true) async throws -> BookTransfer.Result {
        guard let server else { throw ServerError.status(401) }
        let result = try await BookTransfer.shared.migrate(id, server: server, removeDeviceCopy: removeDeviceCopy)
        reloadDeviceBooks()
        if self.server === server { applyFilters() }
        return result
    }

    func purgeDuplicateDeviceBook(_ id: UUID) async throws {
        let current = try DeviceLibrary.book(id)
        if current.deletedAt == nil {
            try DeviceLibrary.trash(id)
        }
        try DeviceLibrary.purge(id)
        reloadDeviceBooks()
        try? refreshDeviceTrash()
        await refreshArchive()
    }

    func deviceToc(bookID: UUID, selection: DeviceTocSelection?, apply: Bool) async throws -> [DeviceTxtChapter] {
        let chapters = try await ReadingRules.deviceToc(bookID: bookID, selection: selection, apply: apply)
        if apply { reloadDeviceBooks() }
        return chapters
    }

    private func projectCatalogMirror(
        _ entries: [CatalogSyncEntry],
        libraryID: String,
        isPersonal: Bool
    ) -> [ServerBook] {
        let previous = (serverBooks + serverRecentBooks).reduce(into: [String: ServerBook]()) { books, book in
            if books[book.id] == nil { books[book.id] = book }
        }
        let groups = Dictionary(grouping: entries, by: \.libraryBookId)
        return groups.values.compactMap { versions in
            let readable = versions.filter { ["epub", "txt"].contains($0.sourceFormat) }
            guard let entry = readable.first(where: { $0.id == $0.defaultVersionLinkId }) ?? readable.first else { return nil }
            return entry.serverBook(libraryID: libraryID, isPersonal: isPersonal, previous: previous[entry.bookVersionId])
        }
    }
}
