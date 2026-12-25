import Foundation

extension AppModel {
    func refreshInstancePolicy() async throws {
        guard let connection = server, let account = connection.account else { return }
        let policy = try await connection.instanceInfo()
        guard !Task.isCancelled, server === connection, connection.account == account else { return }
        instance = policy
    }

    func refreshSettingsData() async throws {
        guard let connection = server else { return }
        let goalsRevision = readingGoalsWriteRevision
        async let account = connection.currentAccount()
        async let policy = connection.instanceInfo()
        async let preferences = connection.preferences(settingsRevision: goalsRevision)
        async let version = try? connection.versionInfo()
        let result = try await (account, policy, preferences, version)
        guard server === connection else { return }
        activeAccount = result.0
        instance = result.1
        applyServerPreferences(result.2, readingGoalsRevision: goalsRevision)
        instanceVersion = result.3?.version
    }

    func refreshReadingHome(includeRecentReading: Bool = true) async throws {
        if let connection = server {
            let account = connection.account
            let includeHidden = showsHiddenBooks
            async let summary = connection.readingSummary(today: Self.today, showHidden: includeHidden)
            if includeRecentReading {
                try await refreshRecentReading(using: connection)
            }
            let stats = try await summary
            guard !Task.isCancelled, server === connection, connection.account == account, showsHiddenBooks == includeHidden else { return }
            serverReadingSummary = stats
            persistArchiveSnapshot(for: connection.account)
        }
        try refreshReadingSummary()
    }

    func refreshRecentReading(using connection: BookDockServer) async throws {
        guard server === connection, let account = connection.account else { return }
        let request = UUID()
        let includeHidden = showsHiddenBooks
        recentReadingRequest = request
        let books = try await connection.books(
            filter: BookQueryFilter(sortBy: .lastReadAt, sortOrder: .desc, readStatus: .reading, showHidden: includeHidden), limit: 24
        )
        guard !Task.isCancelled, server === connection, connection.account == account,
              recentReadingRequest == request, showsHiddenBooks == includeHidden else { return }
        serverRecentBooks = books
        recentReadingRefresh = (account, .now)
    }

    func applyRecentReading(from books: [ServerBook]) {
        let hidden = showsHiddenBooks ? nil : makeHiddenServerLookup()
        recentReadingRequest = nil
        serverRecentBooks = Array(books
            .filter { $0.readStatus == .reading && $0.lastReadAt != nil && (showsHiddenBooks || ($0.effectiveHidden != true && hidden?.isHidden($0) != true)) }
            .sorted { ($0.lastReadAt ?? 0, $0.id) > ($1.lastReadAt ?? 0, $1.id) }
            .prefix(24))
        if let account = server?.account { recentReadingRefresh = (account, .now) }
    }

    var hasFreshRecentReading: Bool {
        guard let recentReadingRefresh, recentReadingRefresh.account == server?.account else { return false }
        return recentReadingRefresh.time.duration(to: .now) < .seconds(5)
    }

    func refreshVisibleLibrary(allowRecentRefresh: Bool = false) async {
        guard publication == nil, let connection = server, let account = connection.account, libraryIncludesServer else { return }
        if viewingRecentlyDeleted {
            try? await refreshRecentlyDeleted()
            return
        }
        if allowRecentRefresh, let catalogRefresh, catalogRefresh.account == account,
           catalogRefresh.libraryID == (activeLibrary?.id ?? privateLibrary?.id),
           catalogRefresh.filter == currentQueryFilter, catalogRefresh.readingChanges == catalogReadingChanges,
           catalogRefresh.time.duration(to: .now) < .seconds(5) {
            return
        }
        try? await reloadActiveContext(using: connection, includeDirectory: false)
    }

    func storageUsage() throws -> (deviceBytes: Int64, downloadedBytes: Int64, downloads: [ServerBook]) {
        (try DeviceLibrary.storageBytes(in: DeviceBook.library),
         cachedServerBooks.reduce(0) { $0 + $1.bytes }, cachedServerBooks.map(\.book))
    }

    func reloadDeviceCatalog(showHidden: Bool? = nil) throws {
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
                return .server(applyingCatalogProgress(to: fresh), downloaded: downloaded)
            }
            if book.sharedLibraryId == nil, let offline = downloadedBooks.first(where: { $0.id == book.id }) {
                return .server(applyingCatalogProgress(to: offline), downloaded: true)
            }
            return .server(applyingCatalogProgress(to: book), downloaded: downloaded)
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
            if activeLibrary == nil { cacheCatalogVisibility() }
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
            if activeLibrary == nil { cacheCatalogVisibility() }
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
                if activeLibrary == nil { cacheCatalogVisibility() }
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

    func replaceServerBook(_ updated: ServerBook) {
        if let index = serverBooks.firstIndex(where: { $0.id == updated.id && $0.sharedLibraryId == nil }) {
            serverBooks[index] = updated
        }
        if let index = serverRecentBooks.firstIndex(where: { $0.id == updated.id }) {
            serverRecentBooks[index] = updated
        }
        if let index = downloadedBooks.firstIndex(where: { $0.id == updated.id }) {
            downloadedBooks[index] = updated
        }
        // Keep the cached detail for frame-0 SWR display, but mark it stale so the next open revalidates.
        server?.invalidateBookDetailCache(for: updated.id, discard: false)
    }

    func refreshServerTaxonomySilently() async {
        guard let server else { return }
        let privateLibraryID = privateLibrary?.id
        let account = server.account
        async let fetchedShelves = server.shelves(showHidden: true)
        async let fetchedTags = server.privateCatalogTags()
        async let fetchedCategories: (all: [ServerCategory], visible: [ServerCategory])? = {
            guard let libID = privateLibraryID else { return nil }
            return try await server.privateCatalogCategories(in: libID)
        }()
        do {
            let (newShelves, newTags, newCategories) = try await (fetchedShelves, fetchedTags, fetchedCategories)
            guard !Task.isCancelled, self.server === server, server.account == account,
                  privateLibrary?.id == privateLibraryID else { return }
            shelves = newShelves
            catalogShelvesLoaded = true
            try? reloadDeviceCatalog()
            if activeLibrary == nil, let newCategories {
                (tags, visiblePrivateTags) = newTags
                (categories, visiblePrivateCategories) = newCategories
                loadedDirectoryID = privateLibraryID
                directoryLoadError = nil
                shelvesLoadError = nil
                cacheCatalogVisibility()
            }
        } catch {
            guard !Task.isCancelled, self.server === server, server.account == account,
                  privateLibrary?.id == privateLibraryID else { return }
            discardCatalogDirectoryIfDenied(error, libraryID: privateLibraryID, account: account)
        }
    }
}
