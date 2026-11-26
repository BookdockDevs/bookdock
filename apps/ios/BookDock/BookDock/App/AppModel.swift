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
        let records = try books.map { try DeviceReadingRecords(content: $0.content).load() }
        readingSummary = try deviceCatalog.readingSummary(records, today: Self.today, remote: serverReadingSummary)
    }

    private static var today: String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter.string(from: .now)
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
        return model
    }
}
#endif
