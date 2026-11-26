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

    var customPaletteId: String? {
        if case .server(let book, _) = self { return book.coverPaletteId }
        return nil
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
    let durationSeconds: Int
    let readingDays: Int?
    let highlights: Int
    let ideas: Int
    let bookmarks: Int
    let lastActivityAt: Int?
    let isDevice: Bool
    let isImported: Bool
    let isCatalogRemoved: Bool
    let deviceBookID: UUID?
    let serverBookID: String?
    let coverKey: String?
    let paletteSeed: String
    let customPaletteId: String?

    var totalNotes: Int { highlights + ideas + bookmarks }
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
}

struct ArchiveBookDetailData {
    let marks: [ArchiveMarkItem]
    let sessions: [ReaderTime]
    let totalSeconds: Int
    let readingDays: Int
    var daily: [BookDockServer.ReadingDailyItem] = []
    var roundCount: Int = 1
    var remainingSeconds: Int? = nil
    var totalWordsRead: Int? = nil
    var earliestDate: String? = nil
}

struct ArchiveStatsSnapshot {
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
    private static let searchHistoryKey = "bookdock.library.searchHistory"

    private(set) var server: BookDockServer?
    private(set) var remoteStore: RemoteReadingStore?
    private(set) var deviceBooks: [DeviceBook] = []
    private(set) var deviceReadStatuses: [UUID: ReaderReadStatus] = [:]
    var appPreferences = AppPreferences.load() { didSet { appPreferences.save() } }
    private(set) var serverPreferences: BookDockServer.Preferences? {
        didSet {
            if let key = serverSettingsKey, let serverPreferences, let data = try? JSONEncoder().encode(serverPreferences) {
                UserDefaults.standard.set(data, forKey: key)
            }
        }
    }
    private(set) var activeAccount: BookDockServer.Account?
    private(set) var instance: BookDockServer.Instance?
    private(set) var instanceVersion: String?
    private(set) var serverRecentBooks: [ServerBook] = []
    private(set) var readingSummary: BookDockServer.ReadingSummary?
    private var serverReadingSummary: BookDockServer.ReadingSummary?
    private(set) var serverArchiveBooks: [BookDockServer.ServerArchiveBook] = []
    private(set) var deviceArchiveEntries: [ArchiveBookEntry] = []
    private(set) var recentDailyReading: [BookDockServer.ReadingDailyItem] = []
    private(set) var archiveOfflineFallback = false
    private(set) var recentlyDeleted: [LibraryBookItem] = []
    private(set) var incomingBooks: [IncomingBookImport] = []
    var pendingImport: IncomingBookImport? { incomingBooks.first }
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
    var selectedCategory: ServerCategory?
    var selectedTag: ServerTag?
    var sourceFilter: LibrarySourceFilter = .all
    var formatFilter: String? = nil
    var readStatusFilter: ReaderReadStatus? = nil
    var sortBy: BookSortField = .lastReadAt
    var sortOrder: BookSortOrder = .desc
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
    private(set) var isRestoringSession = true

    private var toastTask: Task<Void, Never>?
    private var catalogRequest: UUID?
    private var filterTask: Task<Void, Never>?
    private var serverBooksFilter: BookQueryFilter?
    private var loadedDirectoryID: String?

    init() {
        let raw = UserDefaults.standard.string(forKey: Self.viewModeKey)
        if raw == "grid" {
            self.viewMode = .grid2
        } else {
            self.viewMode = LibraryViewMode(rawValue: raw ?? "") ?? .grid2
        }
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
        let onlineRows = serverRecentBooks.map { book in
            if let offline = cached[book.id], (offline.lastReadAt ?? 0) > (book.lastReadAt ?? 0) { return offline }
            return book
        }
        let remote = (onlineRows + downloadedBooks.filter { !online.contains($0.id) })
            .map { LibraryBookItem.server($0, downloaded: cached[$0.id] != nil) }
        return Array((device + remote).filter { $0.progress != nil && $0.readStatus == .reading }
            .sorted { ($0.lastReadAt ?? 0, $0.id) > ($1.lastReadAt ?? 0, $1.id) }.prefix(8))
    }

    func setNormalizeTitle(_ enabled: Bool) async throws {
        guard let connection = server else { appPreferences.normalizeTitle = enabled; return }
        let result = try await connection.setNormalizeTitle(enabled)
        if server === connection { serverPreferences = result }
    }

    private var usesDeviceDirectory: Bool { activeLibrary == nil && (server == nil || sourceFilter == .all || sourceFilter == .device) }

    private var usesServerDirectory: Bool { activeLibrary != nil || (server != nil && sourceFilter != .device) }

    var directoryShelves: [ServerShelf] {
        let local = deviceTaxonomy.shelves.filter { $0.id.hasPrefix("device:") }
        let deviceCounts = Dictionary(uniqueKeysWithValues: deviceTaxonomy.shelves.map { ($0.id, $0.bookCount) })
        let accountShelves = shelves.map { shelf in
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
        let remote = usesServerDirectory ? categories : []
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
        let remote = usesServerDirectory ? tags : []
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

    func directorySort(_ kind: DirectoryKind) -> DirectorySortPreference {
        let value = server == nil ? appPreferences.directorySort[kind] : serverPreferences?.library?[kind]
        return value ?? DirectorySortPreference(mode: .manual)
    }

    func setDirectorySort(_ choice: DirectorySortPreference, kind: DirectoryKind) async throws {
        guard let connection = server else { appPreferences.directorySort[kind] = choice; return }
        let result = try await connection.setDirectorySort(choice, kind: kind)
        if server === connection { serverPreferences = result }
    }

    private func sortedDirectory<Item: DirectoryEntry>(_ items: [Item], kind: DirectoryKind) -> [Item] {
        let input = items.map { DeviceCatalogStore.Sortable(id: $0.id, name: $0.name,
            bookCount: $0.bookCount, createdAt: $0.createdAt ?? 0, updatedAt: $0.updatedAt ?? 0, pinned: $0.pinned) }
        guard let ids = try? deviceCatalog.order(input, preference: directorySort(kind)) else { return items }
        let rows = Dictionary(items.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        return ids.compactMap { rows[$0] }
    }

    var hasActiveFilters: Bool {
        activeLibrary != nil
            || selectedShelf != nil
            || selectedCategory != nil
            || selectedTag != nil
            || sourceFilter != .all
            || formatFilter != nil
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
            tag: selectedTag?.name,
            format: formatFilter,
            readStatus: activeLibrary == nil ? readStatusFilter : nil
        )
    }

    var visibleBooks: [LibraryBookItem] {
        if viewingRecentlyDeleted {
            return applyLocalSearchAndFormat(to: recentlyDeleted)
        }
        let downloadedIDs = Set(downloadedBooks.map(\.id))

        if activeLibrary != nil {
            var items = serverBooks.map { LibraryBookItem.server($0, downloaded: downloadedIDs.contains($0.id)) }
            if sourceFilter == .downloaded {
                items = items.filter(\.isDownloaded)
            } else if sourceFilter == .device {
                return []
            }
            return applyLocalSearchAndFormat(to: items)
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
            let listed = sourceFilter == .downloaded ? serverBooks.filter { downloadedIDs.contains($0.id) } : serverBooks
            let listedIDs = Set(listed.map(\.id))
            let fallback = downloadedBooks.filter { !listedIDs.contains($0.id) }
            let candidates = serverBooksFilter == filter ? fallback : listed + fallback
            let matching = (try? deviceCatalog.matchingServerBooks(candidates, filter: membership)) ?? []
            if serverBooksFilter == filter {
                items.append(contentsOf: listed.map { .server($0, downloaded: downloadedIDs.contains($0.id)) })
            }
            items.append(contentsOf: applyLocalSearchAndFormat(to: matching.map {
                .server($0, downloaded: downloadedIDs.contains($0.id))
            }))
        }

        return sortItemsLocally(items)
    }

    private func applyLocalSearchAndFormat(to items: [LibraryBookItem]) -> [LibraryBookItem] {
        let query = searchText.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return items.filter { item in
            if let formatFilter, item.format.lowercased() != formatFilter.lowercased() {
                return false
            }
            if let readStatusFilter, item.readStatus != readStatusFilter {
                return false
            }
            if !query.isEmpty {
                let matchesTitle = item.title.lowercased().contains(query)
                let matchesAuthor = item.author?.lowercased().contains(query) ?? false
                return matchesTitle || matchesAuthor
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
        return ids.compactMap { byID[$0] }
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
        let books = try DeviceBook.list(includeRemoved: true) + DeviceBook.list(deleted: true)
        var records: [ReaderDeviceRecords] = []
        var entries: [ArchiveBookEntry] = []
        for book in books {
            let record = try DeviceReadingRecords(content: book.content).load()
            records.append(record)
            let duration = record.sessions.reduce(0) { $0 + $1.durationSeconds }
            let highlights = record.marks.filter { $0.type == .highlight }.count
            let ideas = record.marks.filter { $0.type == .note }.count
            let bookmarks = record.marks.filter { $0.type == .bookmark }.count
            if duration > 0 || !record.marks.isEmpty {
                let uniqueDays = Set(record.sessions.filter { $0.durationSeconds >= 60 }.map(\.date)).count
                let latestSessionMs = record.sessions.compactMap { $0.endedAt ?? $0.startedAt }.max()
                let lastActivity = max(record.lastReadAt ?? 0, latestSessionMs ?? 0)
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
                    customPaletteId: nil
                ))
            }
        }
        deviceArchiveEntries = entries
        var merged = try deviceCatalog.readingSummary(records, today: Self.today, remote: serverReadingSummary)
        merged.currentStreak = serverReadingSummary?.currentStreak
        readingSummary = merged
    }

    var archiveBooks: [ArchiveBookEntry] {
        let remoteEntries: [ArchiveBookEntry] = serverArchiveBooks.map { item in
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
                customPaletteId: item.coverPaletteId
            )
        }
        return (deviceArchiveEntries + remoteEntries).sorted {
            ($0.lastActivityAt ?? 0, $0.durationSeconds, $0.id) > ($1.lastActivityAt ?? 0, $1.durationSeconds, $1.id)
        }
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
            guard duration > 0 || !record.marks.isEmpty else { return nil }
            return ArchiveBookEntry(
                id: "device:\(deviceBook.id.uuidString)",
                title: deviceBook.title,
                author: deviceBook.authors?.first,
                format: deviceBook.format,
                readStatus: record.status,
                progress: record.fraction.map { $0 * 100 },
                durationSeconds: duration,
                readingDays: Set(record.sessions.filter { $0.durationSeconds >= 60 }.map(\.date)).count,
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
                customPaletteId: nil
            )
        case .server(let serverBook, _):
            return archiveBooks.first(where: { $0.serverBookID == serverBook.id })
        }
    }

    func refreshArchive() async {
        try? refreshReadingSummary()
        let weekRange = Self.currentWeekRange()
        guard let connection = server else {
            archiveOfflineFallback = false
            recentDailyReading = localDailyReading(from: weekRange.from, to: weekRange.to)
            return
        }
        do {
            async let homeTask: Void = refreshReadingHome()
            async let booksTask = connection.archiveBooks()
            async let dailyTask = connection.readingDaily(from: weekRange.from, to: weekRange.to)
            let (_, fetched, daily) = try await (homeTask, booksTask, dailyTask)
            guard server === connection else { return }
            serverArchiveBooks = fetched
            recentDailyReading = daily
            archiveOfflineFallback = false
        } catch where BookDockServer.isTransportFailure(error) {
            archiveOfflineFallback = true
            recentDailyReading = localDailyReading(from: weekRange.from, to: weekRange.to)
        } catch {
            // Keep existing cached archive data on transient errors
        }
    }

    func loadArchiveStats(from: String?, to: String?, includeYearlyHeatmap: Bool) async throws -> ArchiveStatsSnapshot {
        let today = Self.today
        let yearAgo = Self.dayString(daysOffset: -364)
        guard let connection = server else {
            return localArchiveStats(from: from, to: to, yearFrom: yearAgo, today: today)
        }
        do {
            async let summaryTask = connection.readingSummary(today: today, from: from, to: to)
            async let dailyTask = connection.readingDaily(from: from, to: to)
            async let hourlyTask = connection.readingHourly(from: from, to: to)
            async let byBookTask = connection.readingByBook(from: from, to: to)
            async let byCategoryTask = connection.readingByCategory(from: from, to: to)
            async let byTagTask = connection.readingByTag(from: from, to: to)
            if includeYearlyHeatmap {
                async let yearlyTask = connection.readingDaily(from: yearAgo, to: today)
                let (summary, daily, hourly, byBook, byCategory, byTag, yearly) = try await (
                    summaryTask, dailyTask, hourlyTask, byBookTask, byCategoryTask, byTagTask, yearlyTask
                )
                return ArchiveStatsSnapshot(
                    summary: summary,
                    daily: daily,
                    yearlyDaily: yearly,
                    hourly: hourly,
                    byBook: byBook,
                    byCategory: byCategory,
                    byTag: byTag
                )
            } else {
                let (summary, daily, hourly, byBook, byCategory, byTag) = try await (
                    summaryTask, dailyTask, hourlyTask, byBookTask, byCategoryTask, byTagTask
                )
                return ArchiveStatsSnapshot(
                    summary: summary,
                    daily: daily,
                    yearlyDaily: [],
                    hourly: hourly,
                    byBook: byBook,
                    byCategory: byCategory,
                    byTag: byTag
                )
            }
        } catch where BookDockServer.isTransportFailure(error) {
            return localArchiveStats(from: from, to: to, yearFrom: yearAgo, today: today)
        }
    }

    private func localDailyReading(from: String?, to: String?) -> [BookDockServer.ReadingDailyItem] {
        var byDate: [String: Int] = [:]
        for book in deviceBooks {
            guard let record = try? DeviceReadingRecords(content: book.content).load() else { continue }
            for session in record.sessions {
                if let from, session.date < from { continue }
                if let to, session.date > to { continue }
                byDate[session.date, default: 0] += session.durationSeconds
            }
        }
        return byDate.keys.sorted().map { BookDockServer.ReadingDailyItem(date: $0, durationSeconds: byDate[$0] ?? 0) }
    }

    private func localArchiveStats(from: String?, to: String?, yearFrom: String, today: String) -> ArchiveStatsSnapshot {
        var dailyMap: [String: Int] = [:]
        var yearlyMap: [String: Int] = [:]
        var hourlyMap: [Int: (seconds: Int, dates: Set<String>)] = [:]
        var byBookItems: [BookDockServer.ReadingBookStatItem] = []
        let calendar = Calendar.current

        for book in deviceBooks {
            guard let record = try? DeviceReadingRecords(content: book.content).load() else { continue }
            var bookSeconds = 0
            var bookDaySeconds: [String: Int] = [:]
            for session in record.sessions {
                if session.date >= yearFrom && session.date <= today {
                    yearlyMap[session.date, default: 0] += session.durationSeconds
                }
                if let from, session.date < from { continue }
                if let to, session.date > to { continue }
                dailyMap[session.date, default: 0] += session.durationSeconds
                bookSeconds += session.durationSeconds
                bookDaySeconds[session.date, default: 0] += session.durationSeconds
                if let startMs = session.startedAt {
                    let hour = calendar.component(.hour, from: Date(timeIntervalSince1970: TimeInterval(startMs) / 1000))
                    var current = hourlyMap[hour] ?? (0, [])
                    current.seconds += session.durationSeconds
                    current.dates.insert(session.date)
                    hourlyMap[hour] = current
                }
            }
            if bookSeconds > 0 {
                let validDays = bookDaySeconds.values.filter { $0 >= 60 }.count
                byBookItems.append(BookDockServer.ReadingBookStatItem(
                    bookId: book.id.uuidString,
                    title: book.title,
                    author: book.authors?.first,
                    coverKey: nil,
                    coverPaletteId: nil,
                    coverPaletteKey: book.id.uuidString,
                    progress: record.fraction.map { $0 * 100 },
                    durationSeconds: bookSeconds,
                    days: validDays,
                    readStatus: record.status
                ))
            }
        }

        let daily = dailyMap.keys.sorted().map { BookDockServer.ReadingDailyItem(date: $0, durationSeconds: dailyMap[$0] ?? 0) }
        let yearlyDaily = yearlyMap.keys.sorted().map { BookDockServer.ReadingDailyItem(date: $0, durationSeconds: yearlyMap[$0] ?? 0) }
        let hourly = (0..<24).compactMap { hour -> BookDockServer.ReadingHourlyItem? in
            guard let item = hourlyMap[hour], item.seconds > 0 else { return nil }
            return BookDockServer.ReadingHourlyItem(hour: hour, durationSeconds: item.seconds, days: item.dates.count)
        }
        let scopedSeconds = daily.reduce(0) { $0 + $1.durationSeconds }
        let scopedDays = daily.filter { $0.durationSeconds >= 60 }.count
        let summary = BookDockServer.ReadingSummary(
            totalSeconds: readingSummary?.totalSeconds ?? scopedSeconds,
            todaySeconds: readingSummary?.todaySeconds ?? (dailyMap[today] ?? 0),
            totalBooks: readingSummary?.totalBooks ?? byBookItems.count,
            totalDays: scopedDays,
            currentStreak: readingSummary?.currentStreak ?? 0,
            longestStreak: nil,
            totalWordsRead: nil,
            firstRecordedDate: daily.first?.date,
            scope: BookDockServer.ReadingSummaryScope(
                totalSeconds: scopedSeconds,
                totalBooks: byBookItems.count,
                totalDays: scopedDays,
                longestStreak: 0
            )
        )
        return ArchiveStatsSnapshot(
            summary: summary,
            daily: daily,
            yearlyDaily: yearlyDaily,
            hourly: hourly,
            byBook: byBookItems.sorted { $0.durationSeconds > $1.durationSeconds },
            byCategory: [],
            byTag: []
        )
    }

    func loadArchiveDetail(for entry: ArchiveBookEntry) async throws -> ArchiveBookDetailData {
        if let deviceID = entry.deviceBookID {
            let content = ReadingContent.device(bookID: deviceID, revisionID: "initial")
            let record = try DeviceReadingRecords(content: content).load()
            let marks = record.marks.map { mark in
                ArchiveMarkItem(
                    id: mark.id,
                    type: mark.type,
                    text: mark.text,
                    note: mark.note,
                    chapter: mark.chapter,
                    color: mark.color,
                    createdAt: nil
                )
            }
            let totalSeconds = record.sessions.reduce(0) { $0 + $1.durationSeconds }
            let byDate = Dictionary(grouping: record.sessions, by: \.date).mapValues { $0.reduce(0) { $0 + $1.durationSeconds } }
            let daily = byDate.keys.sorted().map { BookDockServer.ReadingDailyItem(date: $0, durationSeconds: byDate[$0] ?? 0) }
            let days = byDate.values.filter { $0 >= 60 }.count
            return ArchiveBookDetailData(
                marks: marks,
                sessions: record.sessions,
                totalSeconds: totalSeconds,
                readingDays: days,
                daily: daily,
                earliestDate: daily.first?.date
            )
        }
        guard let server, let serverID = entry.serverBookID else {
            return ArchiveBookDetailData(marks: [], sessions: [], totalSeconds: entry.durationSeconds, readingDays: entry.readingDays ?? 0)
        }
        async let annotationsTask = server.archiveBookAnnotations(bookVersionID: serverID)
        async let overviewTask: BookDockServer.ReadingBookOverview? = try? await server.readingBookOverview(bookID: serverID)
        let (annotations, overview) = try await (annotationsTask, overviewTask)
        let marks = annotations.map { item in
            ArchiveMarkItem(
                id: item.id,
                type: item.type,
                text: item.text ?? "",
                note: item.note,
                chapter: item.chapter,
                color: item.color ?? "yellow",
                createdAt: item.createdAt
            )
        }
        if let overview {
            return ArchiveBookDetailData(
                marks: marks,
                sessions: overview.sessions.items,
                totalSeconds: max(entry.durationSeconds, overview.ledger.totalSeconds),
                readingDays: max(entry.readingDays ?? 0, overview.ledger.readingDays),
                daily: overview.stats.daily,
                roundCount: max(1, overview.ledger.rounds.count),
                remainingSeconds: overview.stats.remainingSeconds.map { Int($0.rounded()) },
                totalWordsRead: overview.ledger.totalWordsRead,
                earliestDate: overview.ledger.earliestDate ?? overview.stats.daily.first?.date
            )
        }
        let sessions = (try? await server.readingTimes(book: serverID)) ?? []
        let byDate = Dictionary(grouping: sessions, by: \.date).mapValues { $0.reduce(0) { $0 + $1.durationSeconds } }
        let daily = byDate.keys.sorted().map { BookDockServer.ReadingDailyItem(date: $0, durationSeconds: byDate[$0] ?? 0) }
        let sessionTotal = sessions.reduce(0) { $0 + $1.durationSeconds }
        let days = byDate.values.filter { $0 >= 60 }.count
        return ArchiveBookDetailData(
            marks: marks,
            sessions: sessions,
            totalSeconds: max(entry.durationSeconds, sessionTotal),
            readingDays: max(entry.readingDays ?? 0, days),
            daily: daily,
            earliestDate: daily.first?.date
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
        deviceTaxonomy = try deviceCatalog.project(snapshot, books: deviceBooks, accountShelves: accountCatalogShelves)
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
            if let fresh = serverBooks.first(where: { $0.id == book.id && $0.sharedLibraryId == book.sharedLibraryId }) {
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
        tags: FieldUpdate<[String]> = .unchanged
    ) async throws -> ServerBook? {
        var organization: [String: Any] = [:]
        if case .set(let path) = categoryPath { organization["categoryPath"] = path as Any? ?? NSNull() }
        if case .set(let names) = tags { organization["tags"] = names }
        switch book {
        case .device(let deviceBook, _):
            var membership = deviceMembership(for: deviceBook)
            if case .set(let path) = categoryPath { membership.categoryPath = path }
            if case .set(let names) = tags { membership.tags = names }
            try DeviceLibrary.editFullMetadata(deviceBook.id, title: title, authors: authors, metadata: metadata) {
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
                organization: organization.isEmpty ? nil : organization)
            guard self.server === server else { throw CancellationError() }
            replaceServerBook(updated)
            applyFilters()
            if !organization.isEmpty { await refreshServerTaxonomySilently() }
            return updated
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
        async let fetchedShelves = try? server.shelves()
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
            if let newTags { tags = newTags.filter { !$0.hidden } }
            if let newCategories { categories = newCategories.filter { !$0.hidden } }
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
            self.remoteStore?.stop()
            self.filterTask?.cancel()
            self.catalogRequest = nil
            self.serverBooksFilter = nil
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
            self.instance = nil
            self.instanceVersion = nil
            self.serverPreferences = nil
            self.serverRecentBooks = []
            self.serverReadingSummary = nil
            self.serverArchiveBooks = []
            self.archiveOfflineFallback = false
            self.recentlyDeleted = self.recentlyDeleted.filter(\.isDevice)
            try? self.reloadDeviceCatalog()
            try? self.refreshReadingSummary()
            self.showToast(.info, bookDockText("已退出登录"))
            Task { try? await server.logout() }
        }
    }

    func refreshAll() async throws {
        guard let server else { return }
        async let libsTask = server.allLibraries()
        async let shelvesTask = server.shelves()
        let libs = try await libsTask
        let fetchedShelves = (try? await shelvesTask) ?? []
        guard self.server === server, !Task.isCancelled else { return }
        privateLibrary = libs.privateLibrary
        sharedLibraries = libs.shared
        shelves = fetchedShelves
        try reloadDeviceCatalog()

        if let activeLibrary, !sharedLibraries.contains(where: { $0.id == activeLibrary.id }) {
            self.activeLibrary = nil
            self.serverBooks = []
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
        let filter = currentQueryFilter
        let targetLibraryID = activeLib?.id ?? privateLibrary?.id
        let loadDirectory = includeDirectory || loadedDirectoryID != targetLibraryID
        func isCurrent() -> Bool {
            !Task.isCancelled && self.server === server && catalogRequest == request
                && !viewingRecentlyDeleted && activeLibrary?.id == activeLib?.id && currentQueryFilter == filter
        }

        async let booksTask: [ServerBook] = {
            if let activeLib {
                return try await server.books(in: activeLib, filter: filter)
            }
            return try await server.books(filter: filter)
        }()

        async let categoriesTask: [ServerCategory] = {
            guard loadDirectory, let targetLibraryID else { return [] }
            return (try? await server.categories(in: targetLibraryID)) ?? []
        }()

        async let tagsTask: [ServerTag] = {
            guard loadDirectory else { return [] }
            if let activeLib {
                return (try? await server.tags(in: activeLib.id)) ?? []
            }
            return (try? await server.tags()) ?? []
        }()

        do {
            let (fetchedBooks, fetchedCategories, fetchedTags) = try await (booksTask, categoriesTask, tagsTask)
            guard isCurrent() else { return }
            serverBooks = fetchedBooks
            serverBooksFilter = filter
            if loadDirectory {
                categories = fetchedCategories.filter { !$0.hidden }
                tags = fetchedTags.filter { !$0.hidden }
                loadedDirectoryID = targetLibraryID
            }
        } catch {
            if isCurrent() { throw error }
        }
    }

    func applyFilters() {
        filterTask?.cancel()
        guard server != nil, !viewingRecentlyDeleted, sourceFilter != .device,
              selectedShelf?.id.hasPrefix("device:") != true else { return }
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
        serverBooksFilter = nil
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
        filterTask?.cancel()
        if changedLibrary {
            serverBooks = []
            serverBooksFilter = nil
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
        searchText = ""
        filterTask = Task {
            try? await reloadActiveContext()
        }
    }

    func openBook(_ item: LibraryBookItem) {
        switch item {
        case .device(let book, _):
            open(ReadingPublication(
                title: book.title,
                input: book.directory.appendingPathComponent("book.epub"),
                content: book.content,
                format: book.format
            ))
        case .server(let book, _):
            guard let server, let remoteStore else { return }
            Task {
                await runBusy {
                    let pub = try await remoteStore.open(book, from: server)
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
                self.showToast(.info, bookDockText("已移除离线缓存"))
            }
        }
    }

    func importDeviceFile(_ file: URL) {
        Task {
            await runBusy {
                let pub = try await DevicePublicationImport.importFile(file, normalizeTitle: self.normalizeTitle)
                try self.finishIncomingFile(file)
                self.reloadDeviceBooks()
                self.showToast(.success, bookDockText("已导入到本机书架"))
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
            try await Task.detached(priority: .userInitiated) { try IncomingBookImport.receive(url) }.value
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
            guard allowsServerUpload else { alertMessage = ServerError.status(403).localizedDescription; return }
            uploadFileToServer(file)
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

    func moveToTrash(_ item: LibraryBookItem) async throws {
        switch item {
        case .device(let book, _):
            try DeviceLibrary.trash(book.id)
            reloadDeviceBooks()
            try refreshDeviceTrash()
            return
        case .server(let book, _):
            guard let connection = server, activeLibrary == nil else { throw ServerError.status(403) }
            try await connection.moveToTrash(book.id)
            guard server === connection else { return }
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
        try? await remoteStore.flush(using: server)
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

    private func activate(_ connection: BookDockServer) throws {
        guard let account = connection.account else { throw ServerError.status(401) }
        remoteStore?.stop()
        filterTask?.cancel()
        catalogRequest = nil
        serverBooksFilter = nil
        loadedDirectoryID = nil
        remoteStore = RemoteReadingStore(account: account)
        server = connection
        if let key = serverSettingsKey, let data = UserDefaults.standard.data(forKey: key) {
            serverPreferences = try? JSONDecoder().decode(BookDockServer.Preferences.self, from: data)
        } else {
            serverPreferences = nil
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
