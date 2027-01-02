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
    case gridAuto
    case grid2
    case grid3
    case list
    case gallery

    var isGrid: Bool { self == .gridAuto || self == .grid2 || self == .grid3 }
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

    var progressDisplayText: String? {
        guard let progress, progress.isFinite, progress > 0 else { return nil }
        if progress < 1 { return "<1%" }
        if progress >= 100 { return "100%" }
        return "\(min(99, Int(progress.rounded())))%"
    }

    var hasStartedReading: Bool {
        if let progress, progress.isFinite, progress > 0 { return true }
        if let lastReadAt, lastReadAt > 0 { return true }
        return false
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

    var categoryLabel: String? {
        guard case .server(let book, _) = self else { return nil }
        let raw = book.categoryName ?? book.categoryPath?.last
        let trimmed = raw?.trimmingCharacters(in: .whitespacesAndNewlines)
        return (trimmed?.isEmpty == false) ? trimmed : nil
    }

    var tagLabels: [String] {
        let raw: [String] = switch self {
        case .device(let book, _): book.effectiveMetadata.subjects ?? []
        case .server(let book, _): book.tags ?? []
        }
        return raw.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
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

    static let viewModeKey = "bookdock.library.viewMode"
    static let sortByKey = "bookdock.library.sortBy"
    static let sortOrderKey = "bookdock.library.sortOrder"
    static let catalogSortByKey = "bookdock.library.catalogSortBy"
    static let catalogSortOrderKey = "bookdock.library.catalogSortOrder"
    static let sourceFilterKey = "bookdock.library.sourceFilter"
    static let showsHiddenBooksKey = "bookdock.library.showsHiddenBooks"
    static let searchScopeKey = "bookdock.library.searchScope"
    static let searchHistoryKey = "bookdock.library.searchHistory"

    var server: BookDockServer?
    var remoteStore: RemoteReadingStore?
    var deviceBooks: [DeviceBook] = []
    var deviceReadStatuses: [UUID: ReaderReadStatus] = [:]
    var appPreferences = AppPreferences.load() {
        didSet {
            appPreferences.save()
            if appPreferences.readingGoals != oldValue.readingGoals,
               server == nil || serverSupportsReadingGoals == false {
                scheduleWidgetSnapshotSync(immediate: true)
            }
        }
    }
    var localProfile = LocalProfile.load()
    var localAvatarImage: UIImage? = LocalProfile.loadAvatarImage()
    var deviceTimerExpiry: Int?
    /// Tracks whether the connected server supports account-synced `readingGoals` (`PUT/GET /settings`).
    /// `nil` when unknown, `true` when `readingGoals` is present, `false` for confirmed older servers.
    var serverSupportsReadingGoals: Bool?
    @ObservationIgnored var readingGoalsWriteRevision: UInt64 = 0
    var serverPreferences: BookDockServer.Preferences? {
        didSet {
            if let key = serverSettingsKey, let serverPreferences, let data = try? JSONEncoder().encode(serverPreferences) {
                UserDefaults.standard.set(data, forKey: key)
                if let supportKey = serverReadingGoalsSupportKey, let serverSupportsReadingGoals {
                    UserDefaults.standard.set(serverSupportsReadingGoals, forKey: supportKey)
                }
            }
        }
    }
    var activeAccount: BookDockServer.Account? {
        didSet {
            if let key = accountProfileCacheKey, let activeAccount, let data = try? JSONEncoder().encode(activeAccount) {
                UserDefaults.standard.set(data, forKey: key)
            }
        }
    }
    var unreadNotificationCount = 0
    var instance: BookDockServer.Instance? {
        didSet {
            if let key = instanceCacheKey, let instance, let data = try? JSONEncoder().encode(instance) {
                UserDefaults.standard.set(data, forKey: key)
            }
        }
    }
    var instanceVersion: String?
    var serverRecentBooks: [ServerBook] = []
    @ObservationIgnored var recentReadingRequest: UUID?
    @ObservationIgnored var recentReadingRefresh: (account: ServerAccount, time: ContinuousClock.Instant)?
    var readingSummary: BookDockServer.ReadingSummary?
    var serverReadingSummary: BookDockServer.ReadingSummary?
    var yearFinishedBooks: Int?
    var yearFinishedBooksYear: String?
    var serverArchiveBooks: [BookDockServer.ServerArchiveBook] = []
    var deviceArchiveEntries: [ArchiveBookEntry] = []
    var recentDailyReading: [BookDockServer.ReadingDailyItem] = []
    var archiveDailyWeek: String?
    var archiveRemoteDaily: [BookDockServer.ReadingDailyItem] = []
    var archiveRefreshID: UUID?
    var archiveRefreshing = false
    @ObservationIgnored var widgetSyncTask: Task<Void, Never>?
    var pendingWidgetDeepLink: BookDockDeepLink?
    var archiveHasSnapshot = false
    var archiveOfflineFallback = false
    var archiveLoadError: String?
    var archiveRevision = 0
    let archiveStatsCache = KeyedSessionCache<String, ArchiveStatsSnapshot>(maxAge: .seconds(60), limit: 12)
    let archiveBookDetailCache = KeyedSessionCache<String, ArchiveBookDetailData>(maxAge: .seconds(60), limit: 24)
    let archiveChaptersCache = KeyedSessionCache<String, [ArchiveChapter]>(maxAge: .seconds(300), limit: 24)
    var recentlyDeleted: [LibraryBookItem] = []
    var incomingBooks: [IncomingBookImport] = []
    var pendingImport: IncomingBookImport? {
        guard !busy, alertMessage == nil, correspondingUpload == nil else { return nil }
        return incomingBooks.first { !isUploadingFile($0.file) }
    }
    var serverBooks: [ServerBook] = []
    var downloadedBooks: [ServerBook] = []
    var cachedServerBooks: [RemoteReadingStore.CachedBook] = []
    var catalogReadingProgress: [String: RemoteReadingStore.CatalogProgress] = [:]
    @ObservationIgnored var catalogReadingChanges: UInt64 = 0
    @ObservationIgnored var catalogRefresh: (
        account: ServerAccount?, libraryID: String?, filter: BookQueryFilter,
        readingChanges: UInt64, time: ContinuousClock.Instant
    )?
    var privateLibrary: ServerLibrary?
    var sharedLibraries: [ServerLibrary] = []
    var shelves: [ServerShelf] = []
    var catalogShelvesLoaded = false
    var cachedCatalogVisibility: (libraryID: String, rules: CatalogVisibility)?
    var categories: [ServerCategory] = []
    var tags: [ServerTag] = []
    var visiblePrivateCategories: [ServerCategory] = []
    var visiblePrivateTags: [ServerTag] = []
    let deviceCatalog = DeviceCatalogStore()
    var deviceCatalogSnapshot = DeviceCatalogStore.Snapshot()
    var deviceTaxonomy = DeviceCatalogStore.Projection()
    var searchHistory: [String] = []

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
        didSet {
            UserDefaults.standard.set(showsHiddenBooks, forKey: Self.showsHiddenBooksKey)
            if showsHiddenBooks != oldValue {
                scheduleWidgetSnapshotSync(immediate: true)
            }
        }
    }
    var readStatusFilter: ReaderReadStatus? = nil
    var sortBy: BookSortField {
        didSet { UserDefaults.standard.set(sortBy.rawValue, forKey: Self.sortByKey) }
    }
    var sortOrder: BookSortOrder {
        didSet { UserDefaults.standard.set(sortOrder.rawValue, forKey: Self.sortOrderKey) }
    }
    private var catalogSortBy: BookSortField {
        didSet { UserDefaults.standard.set(catalogSortBy.rawValue, forKey: Self.catalogSortByKey) }
    }
    private var catalogSortOrder: BookSortOrder {
        didSet { UserDefaults.standard.set(catalogSortOrder.rawValue, forKey: Self.catalogSortOrderKey) }
    }

    var effectiveSort: (field: BookSortField, order: BookSortOrder) {
        activeLibrary == nil ? (sortBy, sortOrder) : (catalogSortBy, catalogSortOrder)
    }

    func selectSort(_ field: BookSortField) {
        let current = effectiveSort
        let order: BookSortOrder = current.field == field
            ? (current.order == .asc ? .desc : .asc)
            : field.defaultOrder
        if activeLibrary == nil {
            sortBy = field
            sortOrder = order
        } else {
            catalogSortBy = field
            catalogSortOrder = order
        }
        applyFilters()
    }

    var searchText: String = ""
    var searchScope: LibrarySearchScope {
        didSet { UserDefaults.standard.set(searchScope.rawValue, forKey: Self.searchScopeKey) }
    }

    var viewMode: LibraryViewMode {
        didSet { UserDefaults.standard.set(viewMode.rawValue, forKey: Self.viewModeKey) }
    }

    var publication: ReadingPublication?
    var temporaryDirectory: URL?
    var correspondingUpload: CorrespondingUpload?
    var toast: ToastMessage?
    var alertMessage: String?
    var busy = false
    var importingDeviceBook = false
    var refreshing = false
    var isRestoringSession = false
    var restoringPersonalLibraryTitle: String?

    struct ActiveUpload: Identifiable, Equatable {
        let id: String
        let deviceBookID: UUID?
        var progress: UploadTransferProgress
        var isVisible = false
        var files: Set<URL> = []

        var canCancel: Bool {
            switch progress.phase {
            case .preparing, .uploading: return true
            case .processing, .completed: return false
            }
        }
    }

    var activeUploads: [String: ActiveUpload] = [:]
    var highlightedBookID: String?
    var uploadTasks: [String: Task<Void, Never>] = [:]
    var uploadVisibilityTasks: [String: Task<Void, Never>] = [:]
    var highlightClearTask: Task<Void, Never>?

    var visibleFileUploads: [ActiveUpload] {
        activeUploads.values
            .filter { $0.deviceBookID == nil && $0.isVisible }
            .sorted { $0.id < $1.id }
    }

    func activeUpload(for book: LibraryBookItem) -> ActiveUpload? {
        guard let deviceBook = book.deviceBook else { return nil }
        return activeMigration(for: deviceBook.id)
    }

    func activeMigration(for deviceBookID: UUID) -> ActiveUpload? {
        activeUploads.values.first { $0.deviceBookID == deviceBookID }
    }

    func isUploadingFile(_ file: URL) -> Bool {
        activeUploads.values.contains { $0.files.contains(file) }
    }

    func isMigrating(_ book: LibraryBookItem) -> Bool {
        activeUpload(for: book) != nil
    }
    var deviceLibraryLoadError: String?
    var catalogLoadError: String?
    var directoryLoadError: String?
    var shelvesLoadError: String?
    var catalogAccessDenied = false
    var catalogHomeRequest: UUID?
    var deviceTrashLoadError: String?
    var trashLoadError: String?
    var trashRequest: UUID?

    var toastTask: Task<Void, Never>?
    var catalogRequest: UUID?
    var filterTask: Task<Void, Never>?
    var loginRefreshTask: Task<Void, Never>?
    var readerPrefetchTask: Task<Void, Never>?
    var readerOpenTask: Task<Void, Never>?
    var openingBook: ServerBook?
    var readerTransitionSourceID: String?
    enum ServerBookListing: Equatable {
        case none
        case mirror
        case paginated(BookQueryFilter)
    }

    var serverBookListing: ServerBookListing = .none
    var loadedDirectoryID: String?

    init(
        preloadSavedSession: Bool = false,
        savedSessionLoader: @MainActor () -> ServerSession? = { try? ServerSession.load() }
    ) {
        let raw = UserDefaults.standard.string(forKey: Self.viewModeKey)
        if raw == "grid" {
            self.viewMode = .gridAuto
        } else {
            self.viewMode = LibraryViewMode(rawValue: raw ?? "") ?? .gridAuto
        }
        self.sourceFilter = LibrarySourceFilter(rawValue: UserDefaults.standard.string(forKey: Self.sourceFilterKey) ?? "") ?? .all
        self.showsHiddenBooks = UserDefaults.standard.bool(forKey: Self.showsHiddenBooksKey)
        self.sortBy = BookSortField(rawValue: UserDefaults.standard.string(forKey: Self.sortByKey) ?? "") ?? .lastReadAt
        self.sortOrder = BookSortOrder(rawValue: UserDefaults.standard.string(forKey: Self.sortOrderKey) ?? "") ?? .desc
        let savedCatalogSort = BookSortField(rawValue: UserDefaults.standard.string(forKey: Self.catalogSortByKey) ?? "")
        if let savedCatalogSort, BookSortField.catalogFields.contains(savedCatalogSort) {
            self.catalogSortBy = savedCatalogSort
            self.catalogSortOrder = BookSortOrder(rawValue: UserDefaults.standard.string(forKey: Self.catalogSortOrderKey) ?? "")
                ?? savedCatalogSort.defaultOrder
        } else {
            self.catalogSortBy = .createdAt
            self.catalogSortOrder = .desc
        }
        self.searchScope = LibrarySearchScope(rawValue: UserDefaults.standard.string(forKey: Self.searchScopeKey) ?? "") ?? .basic
        self.searchHistory = UserDefaults.standard.stringArray(forKey: Self.searchHistoryKey) ?? []
        if preloadSavedSession, let saved = savedSessionLoader() {
            self.isRestoringSession = true
            self.restoringPersonalLibraryTitle = cachedLibraries(for: saved.account)?.privateLibrary?.name
        }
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
        let name: String?
        if isConnected {
            name = privateLibrary?.name
        } else if isRestoringSession {
            name = restoringPersonalLibraryTitle
        } else {
            name = appPreferences.personalLibraryName
        }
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
        if activeAccount?.role == "owner" || server?.accountInfo?.role == "owner" { return true }
        guard let instance else { return false }
        return instance.allowUserUpload != false
    }

    var allowsServerResourceUpload: Bool {
        guard server != nil else { return false }
        if activeAccount?.role == "owner" || server?.accountInfo?.role == "owner" { return true }
        guard let instance else { return false }
        return instance.allowUserResourceUpload != false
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

    var serverSettingsKey: String? {
        server?.account.map { "bookdock.server.preferences." + ReadingContent.hash([$0.instance.absoluteString, $0.id]) }
    }

    var serverReadingGoalsSupportKey: String? {
        serverSettingsKey.map { $0 + ".supportsReadingGoals" }
    }

    var accountProfileCacheKey: String? {
        server?.account.map { "bookdock.account.profile." + ReadingContent.hash([$0.instance.absoluteString, $0.id]) }
    }

    var instanceCacheKey: String? {
        server?.account.map { "bookdock.instance.policy." + ReadingContent.hash([$0.instance.absoluteString, $0.id]) }
    }

    var recentBooks: [LibraryBookItem] {
        let device = deviceBooks.filter { deviceTaxonomy.visibleIDs.contains($0.id.uuidString) }
            .map { LibraryBookItem.device($0, readStatus: deviceReadStatuses[$0.id] ?? .idle) }
        let downloadedIDs = Set(downloadedBooks.map(\.id))
        let trashedServerIDs = Set(recentlyDeleted.compactMap { $0.serverBook?.id })
        let hidden = !showsHiddenBooks && activeLibrary == nil && !viewingRecentlyDeleted ? makeHiddenServerLookup() : nil
        let catalogReads = serverBooks.filter { book in
            guard let revision = book.revisionId else { return false }
            return catalogReadingProgress[book.id]?.revisionID == revision
        }
        let useOfflineCandidates = archiveOfflineFallback || (!archiveHasSnapshot && serverBookListing == .none)
        let candidates = useOfflineCandidates
            ? (serverRecentBooks + catalogReads + downloadedBooks + cachedServerBooks.map(\.book))
            : (serverRecentBooks + catalogReads)
        var seen = Set<String>()
        let remote = candidates
            .filter { book in
                guard seen.insert(book.id).inserted,
                      book.deletedAt == nil,
                      !trashedServerIDs.contains(book.id) else { return false }
                return showsHiddenBooks || (book.effectiveHidden != true && hidden?.isHidden(book) != true)
            }
            .map {
                LibraryBookItem.server(applyingCatalogProgress(to: $0), downloaded: downloadedIDs.contains($0.id))
            }
            .filter { $0.lastReadAt != nil }
        return Array((device + remote).filter { $0.progress != nil && $0.readStatus == .reading }
            .sorted { ($0.lastReadAt ?? 0, $0.id) > ($1.lastReadAt ?? 0, $1.id) }.prefix(8))
    }

    func applyingCatalogProgress(to book: ServerBook) -> ServerBook {
        catalogReadingProgress[book.id]?.applying(to: book) ?? book
    }

    func setNormalizeTitle(_ enabled: Bool) async throws {
        guard let connection = server else { appPreferences.normalizeTitle = enabled; return }
        guard let account = connection.account else { throw ServerError.status(401) }
        let goalsRevision = readingGoalsWriteRevision
        let result = try await connection.setNormalizeTitle(enabled)
        if server === connection, connection.account == account {
            applyServerPreferences(result, readingGoalsRevision: goalsRevision)
        }
    }

    var readingGoals: ReadingGoalsConfig {
        guard server != nil else { return appPreferences.readingGoals }
        if let remote = serverPreferences?.readingGoals {
            return remote
        }
        if serverSupportsReadingGoals == false {
            return appPreferences.readingGoals
        }
        return ReadingGoalsConfig()
    }

    var isReadingGoalsPending: Bool {
        guard server != nil else { return false }
        return serverPreferences?.readingGoals == nil && serverSupportsReadingGoals == nil
    }

    func applyServerPreferences(_ preferences: BookDockServer.Preferences, readingGoalsRevision: UInt64? = nil) {
        let previousGoals = readingGoals
        var updated = preferences
        if let readingGoalsRevision, readingGoalsRevision != readingGoalsWriteRevision {
            // A response started before a goal write may still carry older goals.
            updated.readingGoals = serverPreferences?.readingGoals
        } else {
            serverSupportsReadingGoals = updated.readingGoals != nil
        }
        serverPreferences = updated
        let currentGoals = readingGoals
        if currentGoals != previousGoals {
            scheduleWidgetSnapshotSync(immediate: true)
            if currentGoals.activeYearlyBooks != nil,
               previousGoals.activeYearlyBooks == nil || yearFinishedBooksYear != Self.currentYearRange().year {
                Task { await refreshYearFinishedBooks() }
            }
        }
    }

    func updateReadingGoals(_ goals: ReadingGoalsConfig) async throws {
        let previous = readingGoals
        guard let connection = server else {
            appPreferences.readingGoals = goals
            if goals.activeYearlyBooks != nil, previous.activeYearlyBooks == nil {
                Task { await refreshYearFinishedBooks() }
            }
            return
        }
        guard let account = connection.account else { throw ServerError.status(401) }
        if serverSupportsReadingGoals == false {
            appPreferences.readingGoals = goals
            if goals.activeYearlyBooks != nil, previous.activeYearlyBooks == nil {
                Task { await refreshYearFinishedBooks() }
            }
            return
        }
        let result = try await connection.updateReadingGoals(goals)
        guard server === connection, connection.account == account else { throw CancellationError() }
        readingGoalsWriteRevision += 1
        if result.readingGoals != nil {
            applyServerPreferences(result)
        } else {
            // Older server stripped unknown `readingGoals` from PUT /settings and returned 200 without it.
            serverSupportsReadingGoals = false
            serverPreferences = result
            appPreferences.readingGoals = goals
            if goals.activeYearlyBooks != nil, previous.activeYearlyBooks == nil {
                Task { await refreshYearFinishedBooks() }
            }
        }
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
        let goalsRevision = readingGoalsWriteRevision
        let result = try await connection.setTrashAutoCleanDays(days)
        if server === connection, connection.account == account {
            applyServerPreferences(result, readingGoalsRevision: goalsRevision)
        }
    }

    var usesDeviceDirectory: Bool { activeLibrary == nil && (server == nil || sourceFilter == .all || sourceFilter == .device) }

    var usesServerDirectory: Bool { activeLibrary != nil || (server != nil && sourceFilter != .device) }

    var directoryShelves: [ServerShelf] {
        directoryShelves(device: deviceTaxonomy, includeHidden: showsHiddenBooks)
    }

    func directoryShelves(device: DeviceCatalogStore.Projection, includeHidden: Bool) -> [ServerShelf] {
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

    func accountShelfKey(_ shelfID: String) -> String? {
        guard let account = server?.account else { return nil }
        return "account:" + ReadingContent.hash([account.instance.absoluteString, account.id, shelfID])
    }

    var accountCatalogShelves: [DeviceCatalogOrganization.Shelf] {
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

    func directoryCategories(device: DeviceCatalogStore.Projection, includeHidden: Bool) -> [ServerCategory] {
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

    func directoryTags(device: DeviceCatalogStore.Projection, includeHidden: Bool) -> [ServerTag] {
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

    struct HiddenServerLookup {
        let hiddenShelfIDs: Set<String>
        let hiddenCategoryPaths: [[Data]]
        let hiddenTagNames: Set<Data>
        let fallbackToEffectiveHidden: Bool
        let shelvesKnown: Bool
        let classificationsKnown: Bool

        func needsDirectory(for book: ServerBook) -> Bool {
            if book.effectiveHidden != nil { return false }
            return (!shelvesKnown && book.sharedLibraryId == nil && book.shelfId != nil)
                || (!classificationsKnown && (book.categoryPath?.isEmpty == false || book.tags?.isEmpty == false))
        }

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

        func isHidden(_ entry: CatalogSyncEntry) -> Bool {
            if entry.hidden { return true }
            if let shelfID = entry.shelfId, hiddenShelfIDs.contains(shelfID) {
                return true
            }
            if !hiddenCategoryPaths.isEmpty, let rawPath = entry.categoryPath, !rawPath.isEmpty {
                let bookPath = rawPath.map { Data($0.utf8) }
                if hiddenCategoryPaths.contains(where: { bookPath.starts(with: $0) }) {
                    return true
                }
            }
            if !hiddenTagNames.isEmpty, !entry.tags.isEmpty {
                if entry.tags.contains(where: { hiddenTagNames.contains(Data($0.utf8)) }) {
                    return true
                }
            }
            return false
        }
    }

    var currentCatalogVisibility: CatalogVisibility {
        CatalogVisibility(
            shelfIDs: activeLibrary == nil ? Set(shelves.lazy.filter(\.hidden).map(\.id)) : [],
            categoryPaths: categories.compactMap { $0.hidden && !$0.path.isEmpty ? $0.path.map { Data($0.utf8) } : nil },
            tagNames: Set(tags.lazy.filter(\.hidden).map { Data($0.name.utf8) })
        )
    }

    func makeHiddenServerLookup() -> HiddenServerLookup {
        let directoryID = activeLibrary?.id ?? privateLibrary?.id
        let directoryLoaded = directoryID != nil && loadedDirectoryID == directoryID
        let current = currentCatalogVisibility
        let cached = cachedCatalogVisibility?.libraryID == directoryID ? cachedCatalogVisibility?.rules : nil
        return HiddenServerLookup(
            hiddenShelfIDs: catalogShelvesLoaded ? current.shelfIDs : current.shelfIDs.union(cached?.shelfIDs ?? []),
            hiddenCategoryPaths: directoryLoaded ? current.categoryPaths : current.categoryPaths + (cached?.categoryPaths ?? []),
            hiddenTagNames: directoryLoaded ? current.tagNames : current.tagNames.union(cached?.tagNames ?? []),
            fallbackToEffectiveHidden: !directoryLoaded || (activeLibrary == nil && !catalogShelvesLoaded),
            shelvesKnown: catalogShelvesLoaded || cached != nil,
            classificationsKnown: directoryLoaded || cached != nil
        )
    }

    func makePrivateHiddenServerLookup() -> HiddenServerLookup {
        let privateID = privateLibrary?.id
        let directoryLoaded = privateID != nil && loadedDirectoryID == privateID
        let cached: CatalogVisibility? = {
            if let cachedCatalogVisibility, cachedCatalogVisibility.libraryID == privateID {
                return cachedCatalogVisibility.rules
            }
            if let privateID, let account = server?.account {
                return CatalogSync.shared.visibility(for: privateID, account: account)
            }
            return nil
        }()
        let shelfIDs = Set(shelves.filter(\.hidden).map(\.id))
        let categoryPaths = directoryLoaded ? categories.filter(\.hidden).map { $0.path.map { Data($0.utf8) } } : []
        let tagNames = directoryLoaded ? Set(tags.filter(\.hidden).map { Data($0.name.utf8) }) : []
        return HiddenServerLookup(
            hiddenShelfIDs: catalogShelvesLoaded ? shelfIDs : shelfIDs.union(cached?.shelfIDs ?? []),
            hiddenCategoryPaths: directoryLoaded ? categoryPaths : (cached?.categoryPaths ?? []),
            hiddenTagNames: directoryLoaded ? tagNames : (cached?.tagNames ?? []),
            fallbackToEffectiveHidden: !directoryLoaded || !catalogShelvesLoaded,
            shelvesKnown: catalogShelvesLoaded || cached != nil,
            classificationsKnown: directoryLoaded || cached != nil
        )
    }

    func cacheCatalogVisibility() {
        guard let account = server?.account, let libraryID = activeLibrary?.id ?? privateLibrary?.id,
              hasServerDirectory else { return }
        var visibility = currentCatalogVisibility
        visibility.directory = CatalogDirectorySnapshot(
            shelves: activeLibrary == nil ? shelves : nil,
            categories: categories, visibleCategories: visiblePrivateCategories,
            tags: tags, visibleTags: visiblePrivateTags
        )
        guard cachedCatalogVisibility?.libraryID != libraryID || cachedCatalogVisibility?.rules != visibility else { return }
        do {
            try CatalogSync.shared.saveVisibility(visibility, for: libraryID, account: account)
            cachedCatalogVisibility = (libraryID, visibility)
        } catch {
            // The live directory remains available if the cache cannot be written.
        }
    }

    var hasServerDirectory: Bool {
        guard let libraryID = activeLibrary?.id ?? privateLibrary?.id else { return false }
        if cachedCatalogVisibility?.libraryID == libraryID, cachedCatalogVisibility?.rules.directory != nil { return true }
        return loadedDirectoryID == libraryID && (activeLibrary != nil || catalogShelvesLoaded)
    }

    func restoreCatalogDirectory(for libraryID: String, account: ServerAccount) {
        guard let rules = CatalogSync.shared.visibility(for: libraryID, account: account) else { return }
        cachedCatalogVisibility = (libraryID, rules)
        guard let directory = rules.directory else { return }
        if activeLibrary != nil, !canManageClassification {
            categories = directory.categories.filter { !$0.hidden }
            tags = directory.tags.filter { !$0.hidden }
        } else {
            (categories, visiblePrivateCategories) = (directory.categories, directory.visibleCategories)
            (tags, visiblePrivateTags) = (directory.tags, directory.visibleTags)
        }
        if let cachedShelves = directory.shelves, !catalogShelvesLoaded {
            shelves = cachedShelves
            if !deviceBooks.isEmpty { try? reloadDeviceCatalog() }
        }
    }

    func discardCatalogDirectoryIfDenied(_ error: Error, libraryID: String?, account: ServerAccount?) {
        guard let status = (error as? ServerError)?.httpStatus, [401, 403, 404].contains(status) else { return }
        discardCatalogDirectory(libraryID: libraryID, account: account, sessionLost: status == 401)
    }

    private func discardCatalogDirectory(libraryID: String?, account: ServerAccount?, sessionLost: Bool = false) {
        guard let account else { return }
        if sessionLost {
            CatalogSync.shared.discardVisibility(for: account)
        } else if let libraryID {
            CatalogSync.shared.discardVisibility(for: account, libraryID: libraryID)
        }
        if sessionLost || (activeLibrary?.id ?? privateLibrary?.id) == libraryID {
            cachedCatalogVisibility = nil
            loadedDirectoryID = nil
            (categories, visiblePrivateCategories) = ([], [])
            (tags, visiblePrivateTags) = ([], [])
            selectedCategory = nil
            selectedTag = nil
        }
        if sessionLost || privateLibrary?.id == libraryID {
            shelves = []
            catalogShelvesLoaded = false
            if selectedShelf?.id.hasPrefix("device:") == false { selectedShelf = nil }
            try? reloadDeviceCatalog()
        }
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

    func sortedDirectory<Item: DirectoryEntry>(_ items: [Item], kind: DirectoryKind) -> [Item] {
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
        sourceFilter != .all
            || formatFilter != nil
            || authorFilter != nil
            || seriesFilter != nil
            || (!viewingRecentlyDeleted && readStatusFilter != nil)
            || (!viewingRecentlyDeleted && !searchText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
    }

    var libraryIncludesServer: Bool {
        server != nil && sourceFilter != .device && selectedShelf?.id.hasPrefix("device:") != true
    }

    var libraryLoadError: String? {
        let includesDevice = activeLibrary == nil && (sourceFilter == .all || sourceFilter == .device)
        if libraryIncludesServer, let error = viewingRecentlyDeleted ? trashLoadError : (catalogLoadError ?? directoryLoadError ?? shelvesLoadError) { return error }
        guard includesDevice else { return nil }
        return viewingRecentlyDeleted ? deviceTrashLoadError : deviceLibraryLoadError
    }

    func recordCatalogLoadFailure(_ error: Error) {
        guard !BookDockServer.isCancellation(error) else { return }
        catalogLoadError = BookDockServer.userFacingMessage(for: error)
        if let status = (error as? ServerError)?.httpStatus, [401, 403, 404].contains(status) {
            catalogAccessDenied = true
            serverBooks = []
            serverBookListing = .none
            discardCatalogDirectory(libraryID: activeLibrary?.id ?? privateLibrary?.id, account: server?.account, sessionLost: status == 401)
            if let account = server?.account, let libraryID = activeLibrary?.id ?? privateLibrary?.id {
                CatalogSync.shared.discard(libraryID: libraryID, account: account)
            }
        }
    }

    var currentQueryFilter: BookQueryFilter {
        BookQueryFilter(
            search: searchText,
            searchScope: searchScope,
            sortBy: effectiveSort.field,
            sortOrder: effectiveSort.order,
            shelfId: activeLibrary == nil && selectedShelf?.id.hasPrefix("device:") != true ? selectedShelf?.id : nil,
            categoryPath: selectedCategory?.path,
            categoryDirectOnly: canSwitchCategoryScope && categoryDirectOnly,
            tag: selectedTag?.name,
            format: formatFilter,
            readStatus: activeLibrary == nil ? readStatusFilter : nil,
            author: authorFilter, series: seriesFilter, showHidden: showsHiddenBooks
        )
    }

    @ObservationIgnored private var cachedVisibleBooks: [LibraryBookItem]?

    var visibleBooks: [LibraryBookItem] {
        // A cache hit must still subscribe the view to the next invalidation.
        access(keyPath: \.visibleBooks)
        if let cachedVisibleBooks { return cachedVisibleBooks }
        let books = withObservationTracking {
            // Switching connections also invalidates a device-only or empty projection.
            _ = server
            return buildVisibleBooks()
        } onChange: { [weak self] in
            // AppModel mutates on MainActor. Invalidate synchronously so another read
            // in the same turn sees the new filters, membership or reading progress.
            MainActor.assumeIsolated {
                guard let self else { return }
                self.withMutation(keyPath: \.visibleBooks) {
                    self.cachedVisibleBooks = nil
                }
            }
        }
        cachedVisibleBooks = books
        return books
    }

    private func buildVisibleBooks() -> [LibraryBookItem] {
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
            var listed = sourceFilter == .downloaded ? serverBooks.filter { downloadedIDs.contains($0.id) } : serverBooks
            // A loaded catalog already defines which books belong in this list.
            if serverBookListing == .none && !catalogAccessDenied {
                let listedIDs = Set(listed.map(\.id))
                listed += downloadedBooks.filter { !listedIDs.contains($0.id) }
            }
            let serverFiltered = serverBookListing == .paginated(filter)
            let matching = serverFiltered ? listed : (try? deviceCatalog.matchingServerBooks(listed, filter: membership)) ?? []
            items.append(contentsOf: applyLocalSearchAndFormat(to: matching.map { book in
                .server(applyingCatalogProgress(to: book), downloaded: downloadedIDs.contains(book.id))
            }, serverFiltered: serverFiltered))
        }

        return sortItemsLocally(items)
    }

    func applyLocalSearchAndFormat(to items: [LibraryBookItem], serverFiltered: Bool = false) -> [LibraryBookItem] {
        let query = searchText.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let hiddenLookup = (!viewingRecentlyDeleted && !showsHiddenBooks) ? makeHiddenServerLookup() : nil
        let visibilityFiltered: Bool
        if case .paginated(let filter) = serverBookListing {
            visibilityFiltered = !filter.showHidden
        } else {
            visibilityFiltered = false
        }
        return items.filter { item in
            if let hiddenLookup {
                if item.deviceBook?.hidden == true { return false }
                if let serverBook = item.serverBook {
                    if hiddenLookup.isHidden(serverBook) { return false }
                    if !visibilityFiltered && hiddenLookup.needsDirectory(for: serverBook) { return false }
                }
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
            if !viewingRecentlyDeleted && !query.isEmpty && !serverFiltered {
                let series = item.deviceBook?.effectiveMetadata.series
                    ?? item.serverBook?.sharedMetadata?.series
                    ?? item.serverBook?.meta?.bookmeta?.series
                let basicFields: [String] = [item.title] + item.allAuthors + (series.map { [$0] } ?? [])
                if basicFields.contains(where: { $0.lowercased().contains(query) }) { return true }
                guard searchScope == .full else { return false }
                let metadata: DeviceBookMetadata? = item.deviceBook?.effectiveMetadata
                    ?? item.serverBook?.sharedMetadata
                    ?? item.serverBook?.meta?.bookmeta
                var fullFields: [String] = [metadata?.description, metadata?.publisher, metadata?.isbn].compactMap { $0 }
                fullFields.append(contentsOf: metadata?.subjects ?? [])
                if let deviceBook = item.deviceBook {
                    let membership = deviceMembership(for: deviceBook)
                    fullFields.append(contentsOf: membership.categoryPath ?? [])
                    fullFields.append(contentsOf: membership.tags)
                } else if let serverBook = item.serverBook {
                    fullFields.append(contentsOf: serverBook.categoryPath ?? [])
                    fullFields.append(contentsOf: serverBook.tags ?? [])
                }
                return fullFields.contains { $0.lowercased().contains(query) }
            }
            return true
        }
    }

    func sortItemsLocally(_ items: [LibraryBookItem]) -> [LibraryBookItem] {
        guard items.count > 1 else { return items }
        let sort = effectiveSort
        let rows: [DeviceCatalogStore.BookSortRow] = items.map { item in
            .init(
                id: item.id,
                title: item.title,
                author: item.author,
                createdAt: item.createdAt.map(Double.init),
                lastReadAt: item.lastReadAt.map(Double.init),
                progress: item.progress,
                size: item.size.map(Double.init),
                pinned: item.deviceBook?.pinned == true || item.serverBook?.pinnedAt != nil
            )
        }
        guard let ids = try? deviceCatalog.orderCatalogBooks(rows, sortBy: sort.field, direction: sort.order) else { return items }
        let byID = Dictionary(items.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        return ids.compactMap { byID[$0] }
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
            deviceLibraryLoadError = nil
        } catch {
            deviceLibraryLoadError = BookDockServer.userFacingMessage(for: error)
            return
        }
        do { try refreshReadingSummary() }
        catch { showError(error) }
    }


    func refreshAll() async throws {
        guard let server else { return }
        let homeRequest = UUID()
        catalogHomeRequest = homeRequest
        defer { if catalogHomeRequest == homeRequest { catalogHomeRequest = nil } }
        let showHidden = showsHiddenBooks
        let currentSortBy = sortBy
        let currentSortOrder = sortOrder
        let goalsRevision = readingGoalsWriteRevision
        let home: BookDockServer.CatalogHome?
        if activeLibrary == nil, !viewingRecentlyDeleted {
            do {
                home = try await server.catalogHome(
                    showHidden: showHidden, sortBy: currentSortBy, sortOrder: currentSortOrder,
                    settingsRevision: goalsRevision
                )
            } catch {
                guard self.server === server, catalogHomeRequest == homeRequest, !Task.isCancelled else { return }
                if (error as? ServerError)?.deniesAccess == true {
                    recordCatalogLoadFailure(error)
                    if (error as? ServerError)?.httpStatus == 401 { throw error }
                }
                home = nil
            }
        } else {
            home = nil
        }
        if let home {
            guard self.server === server, catalogHomeRequest == homeRequest,
                  !Task.isCancelled, activeLibrary == nil, !viewingRecentlyDeleted else { return }
            try server.acceptAccount(home.session)
            activeAccount = home.session
            instance = home.instance
            applyServerPreferences(home.settings, readingGoalsRevision: goalsRevision)
            let homes = home.libraries
            let fetchedPrivate = homes.first { $0.type == "private" }
            if let currentID = privateLibrary?.id, currentID != fetchedPrivate?.id {
                discardCatalogDirectory(libraryID: currentID, account: server.account)
            }
            if let fetched = fetchedPrivate, let current = privateLibrary,
               current.id == fetched.id, (current.updatedAt ?? 0) > (fetched.updatedAt ?? 0) {
                var library = fetched
                library.name = current.name
                library.updatedAt = current.updatedAt
                privateLibrary = library
            } else {
                privateLibrary = fetchedPrivate
            }
            replaceSharedLibraries(homes.filter { $0.type == "shared" })
            shelves = home.shelves
            catalogShelvesLoaded = true
            shelvesLoadError = nil
            directoryLoadError = nil
            categories = home.categories
            visiblePrivateCategories = home.visibleCategories
            tags = home.tags
            visiblePrivateTags = home.visibleTags
            loadedDirectoryID = privateLibrary?.id
            cacheCatalogVisibility()
            serverRecentBooks = home.recent.filter(\.readable)
            if let account = server.account { recentReadingRefresh = (account, .now) }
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
        let libs: (privateLibrary: ServerLibrary?, shared: [ServerLibrary])
        do {
            libs = try await libsTask
        } catch {
            if self.server === server, catalogHomeRequest == homeRequest, !Task.isCancelled {
                recordCatalogLoadFailure(error)
            }
            throw error
        }
        let fetchedShelves: [ServerShelf]?
        var shelvesError: Error?
        do {
            fetchedShelves = try await shelvesTask
        } catch {
            if !BookDockServer.isCancellation(error) { shelvesError = error }
            fetchedShelves = nil
        }
        guard self.server === server, catalogHomeRequest == homeRequest, !Task.isCancelled else { return }
        shelvesLoadError = shelvesError.map { BookDockServer.userFacingMessage(for: $0) }
        if let shelvesError {
            discardCatalogDirectoryIfDenied(shelvesError, libraryID: privateLibrary?.id, account: server.account)
            if (shelvesError as? ServerError)?.httpStatus == 401 { throw shelvesError }
        }
        if let currentID = privateLibrary?.id, currentID != libs.privateLibrary?.id {
            discardCatalogDirectory(libraryID: currentID, account: server.account)
        }
        if let fetched = libs.privateLibrary, let current = privateLibrary, current.id == fetched.id,
           (current.updatedAt ?? 0) > (fetched.updatedAt ?? 0) {
            var library = fetched
            library.name = current.name
            library.updatedAt = current.updatedAt
            privateLibrary = library
        } else {
            privateLibrary = libs.privateLibrary
        }
        replaceSharedLibraries(libs.shared)
        cacheLibraries(for: server.account)
        if let fetchedShelves {
            shelves = fetchedShelves
            catalogShelvesLoaded = true
        }
        try reloadDeviceCatalog()

        if let activeLibrary, !sharedLibraries.contains(where: { $0.id == activeLibrary.id }) {
            self.activeLibrary = nil
            self.serverBooks = []
            self.serverBookListing = .none
            self.categories = []
            self.tags = []
            self.loadedDirectoryID = nil
            self.cachedCatalogVisibility = nil
            if let privateID = privateLibrary?.id, let account = server.account {
                restoreCatalogDirectory(for: privateID, account: account)
            }
        }

        try await reloadActiveContext(using: server)
        guard self.server === server, !Task.isCancelled else { return }
        try refreshDownloads()
        try? await refreshSettingsData()
        try? await refreshReadingHome(includeRecentReading: false)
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
        let readingChanges = catalogReadingChanges
        let loadDirectory = includeDirectory || loadedDirectoryID != targetLibraryID
        let loadShelves = refreshShelves || (activeLib == nil && !catalogShelvesLoaded)
        func isCurrent() -> Bool {
            !Task.isCancelled && self.server === server && server.account == account && catalogRequest == request
                && !viewingRecentlyDeleted && activeLibrary?.id == activeLib?.id
                && activeLibrary?.relation == activeLib?.relation
                && (activeLibrary?.id ?? privateLibrary?.id) == targetLibraryID
        }

        let needsServerSearch = !currentQueryFilter.search.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        async let mirrorTask: (entries: [CatalogSyncEntry], fresh: Bool)? = {
            guard !needsServerSearch, let targetLibraryID else { return nil }
            do {
                return (try await CatalogSync.shared.refresh(libraryID: targetLibraryID, server: server), true)
            } catch {
                if case ReaderServiceError.busy = error, let account,
                   let cached = try? CatalogSync.shared.entries(for: targetLibraryID, account: account) {
                    return (cached, false)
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

        async let shelvesTask: (items: [ServerShelf]?, error: Error?) = {
            guard loadShelves else { return (nil, nil) }
            do { return (try await server.shelves(showHidden: true), nil) }
            catch { return (nil, error) }
        }()

        do {
            let shelvesResult = await shelvesTask
            guard isCurrent() else { return }
            if loadShelves {
                if let error = shelvesResult.error {
                    if !BookDockServer.isCancellation(error) {
                        shelvesLoadError = BookDockServer.userFacingMessage(for: error)
                    }
                    discardCatalogDirectoryIfDenied(error, libraryID: privateLibrary?.id, account: account)
                    if (error as? ServerError)?.httpStatus == 401 { throw error }
                } else {
                    shelvesLoadError = nil
                }
                if let fetched = shelvesResult.items {
                    shelves = fetched
                    catalogShelvesLoaded = true
                    try reloadDeviceCatalog()
                }
            }
            if loadDirectory {
                var errors: [Error] = []
                let fetchedCategories: (all: [ServerCategory], visible: [ServerCategory])?
                let fetchedTags: (all: [ServerTag], visible: [ServerTag])?
                do {
                    fetchedCategories = try await categoriesTask
                } catch {
                    fetchedCategories = nil
                    errors.append(error)
                }
                do {
                    fetchedTags = try await tagsTask
                } catch {
                    fetchedTags = nil
                    errors.append(error)
                }
                guard isCurrent() else { return }
                if errors.isEmpty {
                    if let fetchedCategories { (categories, visiblePrivateCategories) = fetchedCategories }
                    if let fetchedTags { (tags, visiblePrivateTags) = fetchedTags }
                    loadedDirectoryID = targetLibraryID
                    directoryLoadError = nil
                } else {
                    loadedDirectoryID = nil
                    if let error = errors.first(where: { !BookDockServer.isCancellation($0) }) {
                        directoryLoadError = BookDockServer.userFacingMessage(for: error)
                    }
                    for error in errors {
                        discardCatalogDirectoryIfDenied(error, libraryID: targetLibraryID, account: account)
                    }
                    if let error = errors.first(where: { ($0 as? ServerError)?.httpStatus == 401 }) { throw error }
                }
            }
            guard isCurrent() else { return }
            cacheCatalogVisibility()
            let mirror = try await mirrorTask
            guard isCurrent() else { return }
            var fresh = true
            let shelvesKnown = catalogShelvesLoaded || cachedCatalogVisibility?.libraryID == targetLibraryID
            if let entries = mirror?.entries, let targetLibraryID,
               (activeLib != nil || entries.allSatisfy { $0.readStatus != nil && $0.progress != nil }),
               (activeLib != nil || (loadedDirectoryID == targetLibraryID && shelvesKnown)),
               currentQueryFilter.search.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                serverBooks = projectCatalogMirror(entries, libraryID: targetLibraryID, isPersonal: activeLib == nil)
                serverBookListing = .mirror
                fresh = mirror?.fresh == true
                if activeLib == nil, fresh {
                    let recent = entries.filter { $0.readStatus == .reading && $0.lastReadAt != nil }
                    applyRecentReading(from: projectCatalogMirror(recent, libraryID: targetLibraryID, isPersonal: true,
                                                                  includeAllVersions: true))
                }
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
                    let unfiltered = BookQueryFilter(sortBy: filter.sortBy, sortOrder: filter.sortOrder, showHidden: filter.showHidden)
                    if activeLib == nil, filter == unfiltered {
                        applyRecentReading(from: books)
                    }
                    break
                }
            }
            if isCurrent() {
                catalogLoadError = nil
                catalogAccessDenied = false
                if fresh {
                    catalogRefresh = (account, targetLibraryID, currentQueryFilter, readingChanges, .now)
                }
            }
        } catch {
            if isCurrent() {
                recordCatalogLoadFailure(error)
                throw error
            }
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
            _ = try? await reloadActiveContext(includeDirectory: refreshVisibility, refreshShelves: refreshVisibility)
        }
    }

    func updateSharedLibraries(allShared: [ServerLibrary]?, joinedFallback: ServerLibrary) {
        if let allShared {
            replaceSharedLibraries(allShared)
        }
        if let index = sharedLibraries.firstIndex(where: { $0.id == joinedFallback.id }) {
            if !sharedLibraries[index].isJoined { sharedLibraries[index] = joinedFallback }
        } else {
            sharedLibraries.append(joinedFallback)
        }
        cacheLibraries(for: server?.account)
    }

    private func replaceSharedLibraries(_ libraries: [ServerLibrary]) {
        let byID = Dictionary(libraries.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        for previous in sharedLibraries {
            let current = byID[previous.id]
            let managed = previous.relation == "owner" || previous.relation == "admin"
            let stillManages = current?.relation == "owner" || current?.relation == "admin"
            if current == nil || (previous.isJoined && current?.isJoined != true) || (managed && !stillManages) {
                discardCatalogDirectory(libraryID: previous.id, account: server?.account)
            }
        }
        if let id = activeLibrary?.id, let current = byID[id] { activeLibrary = current }
        sharedLibraries = libraries
    }

    func switchLibrary(_ library: ServerLibrary?) {
        guard viewingRecentlyDeleted || activeLibrary?.id != library?.id else { return }
        filterTask?.cancel()
        catalogRequest = nil
        catalogHomeRequest = nil
        refreshing = false
        catalogLoadError = nil
        directoryLoadError = nil
        catalogAccessDenied = false
        serverBooks = []
        serverBookListing = .none
        loadedDirectoryID = nil
        cachedCatalogVisibility = nil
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
        if let targetID = library?.id ?? privateLibrary?.id, let account = server?.account {
            restoreCatalogDirectory(for: targetID, account: account)
            if let cached = try? CatalogSync.shared.entries(for: targetID, account: account) {
                serverBooks = projectCatalogMirror(cached, libraryID: targetID, isPersonal: library == nil)
                serverBookListing = .mirror
            }
        }
        filterTask = Task { _ = try? await reloadActiveContext() }
    }

    func openRecentlyDeleted() {
        filterTask?.cancel()
        catalogRequest = nil
        catalogHomeRequest = nil
        refreshing = false
        viewingRecentlyDeleted = true
        let returningFromSharedLibrary = activeLibrary != nil
        activeLibrary = nil
        if returningFromSharedLibrary {
            loadedDirectoryID = nil
            directoryLoadError = nil
            cachedCatalogVisibility = nil
            (categories, visiblePrivateCategories) = ([], [])
            (tags, visiblePrivateTags) = ([], [])
            if let privateID = privateLibrary?.id, let account = server?.account {
                restoreCatalogDirectory(for: privateID, account: account)
            }
        }
        selectedShelf = nil
        selectedCategory = nil
        selectedTag = nil
        if sourceFilter == .downloaded { sourceFilter = .all }
        Task { _ = try? await refreshRecentlyDeleted() }
    }

    func clearAllFilters() {
        sourceFilter = .all
        formatFilter = nil
        readStatusFilter = nil
        authorFilter = nil
        seriesFilter = nil
        searchText = ""
        searchScope = .basic
        applyFilters()
    }

}
