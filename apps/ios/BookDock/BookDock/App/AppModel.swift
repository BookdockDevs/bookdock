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

    var bookmarkText: BookmarkText { BookmarkText(text: text, contextText: contextText, chapter: chapter) }

    func navigation(in revision: String) -> String? {
        guard locationAvailable != false, revisionID == nil || revisionID == revision else { return nil }
        return [cfiRange, cfiAnchor].compactMap { $0 }.first { $0.hasPrefix("epubcfi(") }
    }
}

struct ArchiveRoundSummary: Identifiable, Hashable {
    let id: String
    let ordinal: Int
    let status: String
    let startedAt: Int?
    let endedAt: Int?
    let totalSeconds: Int?
}

struct ArchiveBookDetailData {
    let marks: [ArchiveMarkItem]
    let sessions: [ReaderTime]
    let totalSeconds: Int
    let readingDays: Int
    var daily: [BookDockServer.ReadingDailyItem] = []
    var roundCount: Int = 1
    var rounds: [ArchiveRoundSummary] = []
    var currentRound: ArchiveRoundSummary? = nil
    var sourceAvailable: Bool = true
    var nextSessionCursor: String? = nil
    var remainingSeconds: Int? = nil
    var totalWordsRead: Int? = nil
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
    private(set) var deviceTimerExpiry: Int?
    private(set) var serverPreferences: BookDockServer.Preferences? {
        didSet {
            if let key = serverSettingsKey, let serverPreferences, let data = try? JSONEncoder().encode(serverPreferences) {
                UserDefaults.standard.set(data, forKey: key)
            }
        }
    }
    private(set) var activeAccount: BookDockServer.Account?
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
    private(set) var archiveOfflineFallback = false
    private(set) var archiveRevision = 0
    private(set) var recentlyDeleted: [LibraryBookItem] = []
    private(set) var incomingBooks: [IncomingBookImport] = []
    var pendingImport: IncomingBookImport? {
        guard !busy, alertMessage == nil, correspondingUpload == nil else { return nil }
        return incomingBooks.first
    }
    private(set) var serverBooks: [ServerBook] = []
    private(set) var downloadedBooks: [ServerBook] = []
    private(set) var privateLibrary: ServerLibrary?
    private(set) var sharedLibraries: [ServerLibrary] = []
    private(set) var shelves: [ServerShelf] = []
    private(set) var categories: [ServerCategory] = []
    private(set) var tags: [ServerTag] = []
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

    var activeLibraryTitle: String {
        if viewingRecentlyDeleted { return bookDockText("最近删除") }
        return activeLibrary?.name ?? bookDockText("个人书库")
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

    var recentBooks: [LibraryBookItem] {
        let device = deviceBooks.filter { deviceTaxonomy.visibleIDs.contains($0.id.uuidString) }
            .map { LibraryBookItem.device($0, readStatus: deviceReadStatuses[$0.id] ?? .idle) }
        let cached = Dictionary(downloadedBooks.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        let online = Set(serverRecentBooks.map(\.id))
        let onlineRows = serverRecentBooks.map { mergingDownloadProgress(into: $0, from: cached[$0.id]) }
        let remote = (onlineRows + downloadedBooks.filter { !online.contains($0.id) })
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

    func setTrashAutoCleanDays(_ days: Int) async throws {
        guard let connection = server else { appPreferences.trashAutoCleanDays = days; return }
        guard let account = connection.account else { throw ServerError.status(401) }
        let result = try await connection.setTrashAutoCleanDays(days)
        if server === connection, connection.account == account { serverPreferences = result }
    }

    private var usesDeviceDirectory: Bool { activeLibrary == nil && (server == nil || sourceFilter == .all || sourceFilter == .device) }

    private var usesServerDirectory: Bool { activeLibrary != nil || (server != nil && sourceFilter != .device) }

    var directoryShelves: [ServerShelf] {
        let local = deviceTaxonomy.shelves.filter { $0.id.hasPrefix("device:") }
        let deviceCounts = Dictionary(uniqueKeysWithValues: deviceTaxonomy.shelves.map { ($0.id, $0.bookCount) })
        let accountShelves = shelves.filter { showsHiddenBooks || !$0.hidden }.map { shelf in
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
        let remote = usesServerDirectory ? categories.filter { showsHiddenBooks || !$0.hidden } : []
        guard usesDeviceDirectory else { return sortedDirectory(remote, kind: .category) }
        let local = Dictionary(uniqueKeysWithValues: deviceTaxonomy.categories.map { ($0.path.map { Data($0.utf8) }, $0) })
        let remotePaths = Set(remote.map { $0.path.map { Data($0.utf8) } })
        let merged = remote.map { item in
            guard let device = local[item.path.map({ Data($0.utf8) })] else { return item }
            var combined = item
            combined.bookCount += device.bookCount
            combined.subtreeBookCount += device.subtreeBookCount
            return combined
        } + deviceTaxonomy.categories.filter { !remotePaths.contains($0.path.map { Data($0.utf8) }) }
        let sorted = sortedDirectory(merged, kind: .category)
        let children = Dictionary(grouping: sorted.filter { $0.path.count == 2 }, by: { Data($0.path[0].utf8) })
        return sorted.filter { $0.path.count == 1 }.flatMap { [$0] + (children[Data($0.path[0].utf8)] ?? []) }
    }

    var directoryTags: [ServerTag] {
        let remote = usesServerDirectory ? tags.filter { showsHiddenBooks || !$0.hidden } : []
        guard usesDeviceDirectory else { return sortedDirectory(remote, kind: .tag) }
        let local = Dictionary(uniqueKeysWithValues: deviceTaxonomy.tags.map { (Data($0.name.utf8), $0) })
        let remoteNames = Set(remote.map { Data($0.name.utf8) })
        let merged = remote.map { item in
            guard let device = local[Data(item.name.utf8)] else { return item }
            var combined = item
            combined.bookCount += device.bookCount
            return combined
        } + deviceTaxonomy.tags.filter { !remoteNames.contains(Data($0.name.utf8)) }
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

    func isServerBookHidden(_ book: ServerBook) -> Bool {
        if book.hidden == true { return true }
        if book.sharedLibraryId == nil, let shelfID = book.shelfId,
           shelves.contains(where: { $0.hidden && $0.id == shelfID }) {
            return true
        }
        if let bookPath = book.categoryPath, !bookPath.isEmpty,
           categories.contains(where: { $0.hidden && !$0.path.isEmpty && bookPath.starts(with: $0.path) }) {
            return true
        }
        if let bookTags = book.tags, !bookTags.isEmpty {
            let hiddenTags = Set(tags.filter(\.hidden).map(\.name))
            if bookTags.contains(where: { hiddenTags.contains($0) }) {
                return true
            }
        }
        return false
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
        for book in serverBooks where showsHiddenBooks || book.hidden != true {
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
        for book in serverBooks where showsHiddenBooks || book.hidden != true {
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
            || readStatusFilter != nil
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
            return applyLocalSearchAndFormat(to: recentlyDeleted)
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
            let rawListed = sourceFilter == .downloaded ? serverBooks.filter { downloadedIDs.contains($0.id) } : serverBooks
            let listed = rawListed.map { mergingDownloadProgress(into: $0, from: offlineByID[$0.id]) }
            let listedIDs = Set(listed.map(\.id))
            let fallback = downloadedBooks.filter { !listedIDs.contains($0.id) }
            let serverFiltered = serverBookListing == .paginated(filter)
            let candidates = serverFiltered ? fallback : listed + fallback
            let matching = (try? deviceCatalog.matchingServerBooks(candidates, filter: membership)) ?? []
            if serverFiltered {
                items.append(contentsOf: listed.map { .server($0, downloaded: downloadedIDs.contains($0.id)) })
            }
            items.append(contentsOf: applyLocalSearchAndFormat(to: matching.map {
                .server($0, downloaded: downloadedIDs.contains($0.id))
            }))
        }

        return sortItemsLocally(items)
    }

    private func applyLocalSearchAndFormat(to items: [LibraryBookItem], serverFiltered: Bool = false) -> [LibraryBookItem] {
        let query = searchText.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return items.filter { item in
            if !viewingRecentlyDeleted && !showsHiddenBooks {
                if item.deviceBook?.hidden == true { return false }
                if let serverBook = item.serverBook, isServerBookHidden(serverBook) { return false }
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
            if let readStatusFilter, item.serverBook?.sharedLibraryId == nil, item.readStatus != readStatusFilter {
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
            alertMessage = error.localizedDescription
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
            let duration = record.sessions.reduce(0) { $0 + $1.durationSeconds }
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
            let duration = record.sessions.reduce(0) { $0 + $1.durationSeconds }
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
        defer { if archiveRefreshID == requestID { archiveRevision += 1 } }
        try? refreshReadingSummary()
        let weekRange = Self.currentWeekRange()
        let localDaily = localDailyReading(from: weekRange.from, to: weekRange.to)
        guard let connection = server else {
            recentDailyReading = localDaily
            archiveOfflineFallback = false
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
        do {
            let fetched = try await books
            guard isCurrent() else { return }
            serverArchiveBooks = fetched
        } catch {
            guard isCurrent() else { return }
            if (error as? ServerError)?.deniesAccess == true { serverArchiveBooks = [] }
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
    }

    func loadArchiveStats(from: String?, to: String?, includeYearlyHeatmap: Bool) async throws -> ArchiveStatsSnapshot {
        let today = Self.today
        let yearAgo = Self.dayString(daysOffset: -364)
        let local = localArchiveStats(from: from, to: to, yearFrom: includeYearlyHeatmap ? yearAgo : nil, today: today)
        guard let connection = server else { return local }
        do {
            async let summaryTask = connection.readingSummary(today: today, from: from, to: to)
            async let dailyTask = connection.readingDaily(from: from, to: to)
            async let hourlyTask = connection.readingHourly(from: from, to: to)
            async let byBookTask = connection.readingByBook(from: from, to: to)
            async let byCategoryTask = connection.readingByCategory(from: from, to: to)
            async let byTagTask = connection.readingByTag(from: from, to: to)
            async let yearlyTask: [BookDockServer.ReadingDailyItem] = includeYearlyHeatmap
                ? connection.readingDaily(from: yearAgo, to: today) : []
            let remote = try await ArchiveStatsSnapshot(summary: summaryTask, daily: dailyTask, yearlyDaily: yearlyTask,
                hourly: hourlyTask, byBook: byBookTask, byCategory: byCategoryTask, byTag: byTagTask)
            guard server === connection, !Task.isCancelled else { throw CancellationError() }
            return try deviceCatalog.mergeReadingStats(remote: remote, device: local)
        } catch where BookDockServer.isTransportFailure(error) {
            guard server === connection, !Task.isCancelled else { throw CancellationError() }
            return local
        }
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
        struct Facts: Decodable {
            struct Chapter: Decodable { let wordCount: Int }
            let chapters: [Chapter]
        }
        let wordCount: Int?
        if book.format == "txt",
           let data = try? Data(contentsOf: book.activePublicationDirectory.appending(component: "txt.json")),
           let facts = try? JSONDecoder().decode(Facts.self, from: data) {
            wordCount = facts.chapters.reduce(0) { $0 + $1.wordCount }
        } else { wordCount = nil }
        return .init(id: book.id.uuidString, title: book.title, author: book.authors?.first,
                     membership: deviceMembership(for: book), records: records,
                     revision: book.content.revisionID, wordCount: wordCount)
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

    func loadArchiveDetail(for entry: ArchiveBookEntry, scope: ArchiveDateScope = .init()) async throws -> ArchiveBookDetailData {
        if entry.isImported && entry.isDevice {
            guard let record = try DeviceHistoryImport.entries().first(where: { $0.id == entry.id }) else {
                throw ReaderServiceError.unavailable
            }
            let marks = record.marks.filter { scope.contains(timestamp: $0.createdAt) }.map { mark in
                ArchiveMarkItem(id: mark.id, type: mark.type, text: mark.text, note: mark.note, chapter: mark.chapter,
                                color: mark.color, createdAt: mark.createdAt, style: mark.style, locationAvailable: false,
                                contextText: mark.contextText, chapterHref: mark.chapterHref, importChapterIndex: mark.importChapterIndex)
            }
            return ArchiveBookDetailData(marks: marks, sessions: [], totalSeconds: scope.isBounded ? 0 : record.durationSeconds, readingDays: 0, sourceAvailable: false)
        }
        if let deviceID = entry.deviceBookID {
            let book = try DeviceLibrary.book(deviceID)
            let record = try DeviceReadingRecords(content: book.content).load()
            let marks = record.marks.filter { scope.contains(timestamp: $0.createdAt) }.map { mark in
                ArchiveMarkItem(
                    id: mark.id,
                    type: mark.type,
                    text: mark.text,
                    note: mark.note,
                    chapter: mark.chapter,
                    color: mark.color,
                    createdAt: mark.createdAt, style: mark.style, cfiRange: mark.cfiRange, cfiAnchor: mark.cfiAnchor,
                    revisionID: mark.revisionId, locationAvailable: mark.locationAvailable, images: mark.images,
                    contextText: mark.contextText, chapterHref: mark.chapterHref, importChapterIndex: mark.importChapterIndex
                )
            }
            let sessions = scope.isBounded
                ? record.sessions.filter { $0.buckets.contains { scope.contains(day: $0.date) } }
                : record.sessions
            let byDate = scope.dailyTotals(sessions)
            let totalSeconds = byDate.values.reduce(0, +)
            let daily = byDate.keys.sorted().map { BookDockServer.ReadingDailyItem(date: $0, durationSeconds: byDate[$0] ?? 0) }
            let days = byDate.values.filter { $0 >= 60 }.count
            let statistics = deviceStatisticsBook(book, record)
            let knownWords = sessions.compactMap { session -> Double? in
                guard let words = DeviceReadingStatistics.knownWords(in: session, book: statistics) else { return nil }
                guard scope.isBounded else { return words }
                let seconds = session.buckets.filter { scope.contains(day: $0.date) }.reduce(0) { $0 + $1.seconds }
                return words * Double(seconds) / Double(max(1, session.durationSeconds))
            }
            let mappedRounds: [ArchiveRoundSummary]
            if let rounds = record.rounds, !rounds.isEmpty {
                mappedRounds = rounds.map {
                    ArchiveRoundSummary(
                        id: "device-round-\($0.ordinal)",
                        ordinal: $0.ordinal,
                        status: $0.status,
                        startedAt: $0.startedAt,
                        endedAt: $0.endedAt,
                        totalSeconds: nil
                    )
                }
            } else {
                let fallbackStatus = record.status == .finished ? "finished" : record.status == .abandoned ? "abandoned" : "reading"
                mappedRounds = [
                    ArchiveRoundSummary(
                        id: "device-round-1",
                        ordinal: 1,
                        status: fallbackStatus,
                        startedAt: record.sessions.compactMap(\.startedAt).min(),
                        endedAt: nil,
                        totalSeconds: totalSeconds
                    )
                ]
            }
            return ArchiveBookDetailData(
                marks: marks,
                sessions: sessions,
                totalSeconds: totalSeconds,
                readingDays: days,
                daily: daily,
                roundCount: mappedRounds.count,
                rounds: mappedRounds,
                currentRound: mappedRounds.last,
                sourceAvailable: book.deletedAt == nil && book.catalogRemoved != true,
                totalWordsRead: knownWords.isEmpty ? nil : Int(knownWords.reduce(0, +).rounded()),
                earliestDate: daily.first?.date, deviceReview: record.review.flatMap { scope.contains(timestamp: $0.createdAt) ? $0 : nil }
            )
        }
        guard let server, let serverID = entry.serverBookID else {
            return ArchiveBookDetailData(marks: [], sessions: [], totalSeconds: entry.durationSeconds, readingDays: entry.readingDays ?? 0, sourceAvailable: resolveLibraryItem(for: entry) != nil)
        }
        let account = server.account
        async let recordsTask = server.archiveBookRecords(bookVersionID: serverID, scope: scope)
        async let overviewTask = server.readingBookOverview(bookID: serverID, scope: scope)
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
                importLocator: item.importLocator
            )
        }
        if let overview {
            let mappedRounds = overview.ledger.rounds
                .sorted { $0.ordinal < $1.ordinal }
                .map {
                    ArchiveRoundSummary(
                        id: $0.id,
                        ordinal: $0.ordinal,
                        status: $0.status,
                        startedAt: $0.startedAt,
                        endedAt: $0.endedAt,
                        totalSeconds: $0.totalSeconds
                    )
                }
            let currentRound = overview.ledger.currentRoundId.flatMap { id in
                mappedRounds.first { $0.id == id }
            } ?? mappedRounds.last
            return ArchiveBookDetailData(
                marks: marks,
                sessions: overview.sessions.items,
                totalSeconds: overview.stats.totalSeconds,
                readingDays: overview.stats.readingDays,
                daily: overview.stats.daily,
                roundCount: max(1, overview.ledger.rounds.count),
                rounds: mappedRounds,
                currentRound: currentRound,
                sourceAvailable: overview.ledger.sourceAvailable ?? (resolveLibraryItem(for: entry) != nil),
                nextSessionCursor: overview.sessions.nextCursor,
                remainingSeconds: scope.isBounded ? nil : overview.stats.remainingSeconds.map { Int($0.rounded()) },
                totalWordsRead: overview.stats.totalWordsRead,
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
            let result = try await (recent, summary)
            guard server === connection else { return }
            serverRecentBooks = result.0
            serverReadingSummary = result.1
        }
        try refreshReadingSummary()
    }

    func storageUsage() throws -> (deviceBytes: Int64, downloadedBytes: Int64, downloads: [ServerBook]) {
        (try DeviceLibrary.storageBytes(in: DeviceBook.library), try remoteStore?.storageBytes() ?? 0, downloadedBooks)
    }

    private func reloadDeviceCatalog() throws {
        let snapshot = try deviceCatalog.load()
        deviceTaxonomy = try deviceCatalog.project(snapshot, books: deviceBooks, accountShelves: accountCatalogShelves, showHidden: showsHiddenBooks)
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

    func loadServerBookDetail(for bookID: String) async throws -> ServerBookDetail {
        guard let server else { throw ServerError.status(401) }
        let detail = try await server.bookDetail(for: bookID)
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
        if let index = serverBooks.firstIndex(where: { $0.id == book.id && $0.sharedLibraryId == libraryID }) {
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
    ) async throws -> ServerBook? {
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
            return nil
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
            let updated = try await server.savePrivateBook(serverBook.id, book: bookPayload,
                organization: organization.isEmpty ? nil : organization, cover: cover)
            guard self.server === server else { throw CancellationError() }
            replaceServerBook(updated)
            applyFilters()
            if !organization.isEmpty { await refreshServerTaxonomySilently() }
            return updated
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
        async let fetchedShelves = try? server.shelves(showHidden: true)
        async let fetchedTags = try? server.tags()
        async let fetchedCategories: [ServerCategory]? = {
            guard let libID = privateLibraryID else { return nil }
            return try? await server.categories(in: libID)
        }()
        let (newShelves, newTags, newCategories) = await (fetchedShelves, fetchedTags, fetchedCategories)
        guard self.server === server else { return }
        if let newShelves {
            shelves = newShelves
            try? reloadDeviceCatalog()
        }
        if activeLibrary == nil {
            if let newTags { tags = newTags }
            if let newCategories { categories = newCategories }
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

    func login(address: String, username: String, password: String) async {
        await runBusy {
            let connection = try BookDockServer(address: address)
            try await connection.login(username: username, password: password)
            try self.activate(connection)
            do {
                try await self.refreshAll()
                self.showToast(.success, bookDockText("已连接到 BookDock"))
            } catch where BookDockServer.isTransportFailure(error) {
                self.showToast(.warning, bookDockText("已登录，但暂时无法拉取书库"))
            }
        }
    }

    func logout() async {
        guard let server else { return }
        await runBusy {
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
        self.server?.clearSessionReads()
        self.remoteStore?.stop()
        self.filterTask?.cancel()
        self.catalogRequest = nil
        self.serverBookListing = .none
        self.loadedDirectoryID = nil
        self.refreshing = false
        self.remoteStore = nil
        self.downloadedBooks = []
        self.server = nil
        self.serverBooks = []
        self.privateLibrary = nil
        self.sharedLibraries = []
        self.shelves = []
        self.categories = []
        self.tags = []
        self.activeLibrary = nil
        self.selectedShelf = nil
        self.selectedCategory = nil
        self.selectedTag = nil
        if self.sourceFilter == .server || self.sourceFilter == .downloaded { self.sourceFilter = .all }
        self.activeAccount = nil
        self.unreadNotificationCount = 0
        self.instance = nil
        self.instanceVersion = nil
        self.serverPreferences = nil
        self.serverRecentBooks = []
        self.serverReadingSummary = nil
        self.serverArchiveBooks = []
        self.archiveRefreshID = nil
        self.archiveDailyWeek = nil
        self.archiveRemoteDaily = []
        self.recentDailyReading = []
        self.archiveOfflineFallback = false
        self.recentlyDeleted = self.recentlyDeleted.filter(\.isDevice)
        try? self.reloadDeviceCatalog()
        try? self.refreshReadingSummary()
    }

    func refreshAll() async throws {
        guard let server else { return }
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
        privateLibrary = libs.privateLibrary
        sharedLibraries = libs.shared
        if let cacheKey = librariesCacheKey(for: server.account),
           let data = try? JSONEncoder().encode(CachedLibraries(privateLibrary: libs.privateLibrary, sharedLibraries: libs.shared)) {
            UserDefaults.standard.set(data, forKey: cacheKey)
        }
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

    func reloadActiveContext(using connection: BookDockServer? = nil, includeDirectory: Bool = true) async throws {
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
                    return try? await CatalogSync.shared.entries(for: targetLibraryID, account: account)
                }
                if await BookDockServer.isTransportFailure(error) { throw error }
                // Older instances and catalogs over the sync limit use pagination.
                return nil
            }
        }()

        async let categoriesTask: [ServerCategory]? = {
            guard loadDirectory, let targetLibraryID else { return nil }
            return try await server.categories(in: targetLibraryID)
        }()

        async let tagsTask: [ServerTag]? = {
            guard loadDirectory else { return nil }
            if let activeLib {
                return try await server.tags(in: activeLib.id)
            }
            return try await server.tags()
        }()

        do {
            let entries = try await mirrorTask
            guard isCurrent() else { return }
            if let entries, let targetLibraryID,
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
            if loadDirectory {
                var complete = true
                do {
                    if let fetched = try await categoriesTask, isCurrent() { categories = fetched }
                } catch {
                    guard isCurrent() else { return }
                    if (error as? ServerError)?.deniesAccess == true { categories = [] }
                    complete = false
                }
                do {
                    if let fetched = try await tagsTask, isCurrent() { tags = fetched }
                } catch {
                    guard isCurrent() else { return }
                    if (error as? ServerError)?.deniesAccess == true { tags = [] }
                    complete = false
                }
                if isCurrent() { loadedDirectoryID = complete ? targetLibraryID : nil }
            }
        } catch {
            if isCurrent() { throw error }
        }
    }

    func applyFilters() {
        guard server != nil, !viewingRecentlyDeleted, sourceFilter != .device,
              selectedShelf?.id.hasPrefix("device:") != true else { return }
        guard !refreshing, serverBookListing != .mirror
                || !currentQueryFilter.search.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return }
        filterTask?.cancel()
        filterTask = Task {
            do {
                try await reloadActiveContext(includeDirectory: false)
            } catch where BookDockServer.isTransportFailure(error) {
                showToast(.warning, bookDockText("网络不可用，显示本地与已离线书籍"))
            } catch {
                alertMessage = error.localizedDescription
            }
        }
    }

    func switchLibrary(_ library: ServerLibrary?) {
        guard viewingRecentlyDeleted || activeLibrary?.id != library?.id else { return }
        filterTask?.cancel()
        serverBooks = []
        serverBookListing = .none
        loadedDirectoryID = nil
        categories = []
        tags = []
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
            } catch {
                alertMessage = error.localizedDescription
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
        Task {
            refreshing = true
            defer { refreshing = false }
            do {
                try await refreshRecentlyDeleted()
            } catch {
                alertMessage = error.localizedDescription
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
        switch item {
        case .device(let book, _):
            guard let fresh = try? DeviceLibrary.book(book.id), fresh.deletedAt == nil, fresh.catalogRemoved != true else { return }
            let anchor = archiveMark?.navigation(in: fresh.content.revisionID)
            if archiveMark != nil && anchor == nil { alertMessage = bookDockText("此位置已不可用。"); return }
            open(ReadingPublication(
                title: fresh.title,
                input: fresh.activePublicationDirectory.appendingPathComponent("book.epub"),
                content: fresh.content,
                format: fresh.format,
                startAnchor: anchor
            ))
        case .server(let book, _):
            guard let server, let remoteStore else { return }
            Task {
                await runBusy {
                    var pub = try await remoteStore.open(book, from: server)
                    guard self.server === server else { throw CancellationError() }
                    pub.startAnchor = archiveMark?.navigation(in: pub.content.revisionID)
                    if archiveMark != nil && pub.startAnchor == nil { throw ReaderServiceError.unavailable }
                    self.open(pub)
                }
            }
        }
    }

    func downloadBook(_ book: ServerBook) {
        guard let server, let remoteStore else { return }
        Task {
            await runBusy {
                try await remoteStore.download(book, from: server)
                try self.refreshDownloads()
                self.showToast(.success, bookDockText("已下载《\(book.title)》供离线阅读"))
            }
        }
    }

    func removeDownload(_ book: ServerBook) {
        Task {
            await runBusy {
                try self.remoteStore?.removeDownload(book.id)
                try self.refreshDownloads()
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
        } catch { alertMessage = error.localizedDescription }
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
                    } catch { model.alertMessage = error.localizedDescription }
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
                        } catch { model.alertMessage = error.localizedDescription }
                    }
                }
            }
            try remoteStore?.removeDownload(book.id)
            try refreshDownloads()
            serverBooks.removeAll { $0.id == book.id }
            serverRecentBooks.removeAll { $0.id == book.id }
        }
        try await refreshRecentlyDeleted()
    }

    func restoreFromTrash(_ item: LibraryBookItem) async throws {
        switch item {
        case .device(let book, _):
            try DeviceLibrary.restore(book.id)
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
            try DeviceLibrary.purge(book.id)
            try refreshDeviceTrash()
            return
        case .server(let book, _):
            guard let connection = server, let deletedAt = book.deletedAt else { throw ServerError.status(403) }
            try await connection.permanentlyDeleteBook(book.id, deletedAt: deletedAt)
            guard server === connection else { return }
            try remoteStore?.removeDownload(book.id)
            try refreshDownloads()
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

    func flushPendingSync() async {
        guard let server, let remoteStore else { return }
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
        publication = nil
        if let temporaryDirectory {
            try? FileManager.default.removeItem(at: temporaryDirectory)
        }
        temporaryDirectory = nil
        reloadDeviceBooks()
        if server != nil {
            try? refreshDownloads()
            Task { try? await refreshReadingHome() }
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

    private func activate(_ connection: BookDockServer) throws {
        guard let account = connection.account else { throw ServerError.status(401) }
        if server != nil, server !== connection { resetAccountState() }
        remoteStore?.stop()
        filterTask?.cancel()
        catalogRequest = nil
        serverBookListing = .none
        loadedDirectoryID = nil
        remoteStore = RemoteReadingStore(account: account)
        server = connection
        if let key = serverSettingsKey, let data = UserDefaults.standard.data(forKey: key) {
            serverPreferences = try? JSONDecoder().decode(BookDockServer.Preferences.self, from: data)
        } else {
            serverPreferences = nil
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
        try refreshDownloads()
    }

    private func refreshDownloads() throws {
        downloadedBooks = try remoteStore?.downloads() ?? []
    }

    private func runBusy(_ operation: @escaping () async throws -> Void) async {
        guard !busy else { return }
        busy = true
        defer { busy = false }
        do { try await operation() }
        catch { alertMessage = error.localizedDescription }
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
    func setShowsHiddenBooks(_ visible: Bool) async throws {
        showsHiddenBooks = visible
        if selectedShelf?.hidden == true && !visible { selectedShelf = nil }
        try reloadDeviceCatalog()
        applyFilters()
        if let server {
            let updated = try await server.shelves(showHidden: true)
            guard self.server === server, showsHiddenBooks == visible else { return }
            shelves = updated
            try reloadDeviceCatalog()
        }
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

    func deleteSelection(_ items: [LibraryBookItem]) async -> CatalogCommands.BatchReceipt {
        var result = CatalogCommands.BatchReceipt()
        let connection = server
        let privateBooks = items.compactMap(\.serverBook).filter { $0.sharedLibraryId == nil }
        let ordinary = privateBooks.filter { $0.kind != "shared" }
        for item in items {
            guard let book = item.deviceBook, result.expectedDeletedAt[book.id] == nil else { continue }
            do {
                result.expectedDeletedAt[book.id] = try DeviceLibrary.trash(book.id, retentionDays: trashAutoCleanDays)
                result.succeeded.append(item.id)
            } catch { result.issues.append(.init(id: item.id, error: error)) }
        }
        if !ordinary.isEmpty {
            do {
                guard let connection, self.server === connection else { throw ServerError.status(401) }
                let response = try await connection.trashBooks(ids: ordinary.map(\.id))
                result.instance = response.data
                result.undo = response.undo
                let failed = Set(response.data.failedIds ?? [])
                result.succeeded += ordinary.filter { !failed.contains($0.id) }.map { "server:" + $0.id }
                result.issues += failed.sorted().map { .init(id: "server:" + $0, error: ReaderServiceError.unavailable) }
            } catch {
                result.issues += ordinary.map { .init(id: "server:" + $0.id, error: error) }
            }
        }
        for book in privateBooks where book.kind == "shared" {
            do {
                guard let connection, self.server === connection else { throw ServerError.status(401) }
                try await connection.bookLifecycle("DELETE", ["books", book.id])
                result.succeeded.append("server:" + book.id)
            } catch { result.issues.append(.init(id: "server:" + book.id, error: error)) }
        }
        result.issues += items.filter { $0.serverBook?.sharedLibraryId != nil }.map { .init(id: $0.id, error: ServerError.status(403)) }
        if self.server === connection {
            let removed = Set(result.succeeded)
            for book in privateBooks where removed.contains("server:" + book.id) {
                try? remoteStore?.removeDownload(book.id)
            }
            serverBooks.removeAll { removed.contains("server:" + $0.id) }
            serverRecentBooks.removeAll { removed.contains("server:" + $0.id) }
            try? refreshDownloads()
        }
        reloadDeviceBooks()
        try? await refreshRecentlyDeleted()
        return result
    }

    func registerBatchDeleteUndo(_ receipt: CatalogCommands.BatchReceipt, undoManager: UndoManager?) {
        guard let undoManager, !receipt.expectedDeletedAt.isEmpty || receipt.undo != nil else { return }
        let connection = server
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
                    if let serverUndo, let connection, model.server === connection {
                        try await connection.undoCatalogMutation(serverUndo)
                        try await model.reloadActiveContext(using: connection)
                        try await model.refreshRecentlyDeleted()
                    }
                    model.showToast(.info, bookDockText("已撤销删除"))
                } catch {
                    model.alertMessage = error.localizedDescription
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
