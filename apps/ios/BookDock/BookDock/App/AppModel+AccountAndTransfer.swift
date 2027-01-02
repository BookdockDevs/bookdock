import Foundation
import SwiftUI

extension AppModel {
    func restoreServer() async {
        defer {
            isRestoringSession = false
            restoringPersonalLibraryTitle = nil
        }
        guard server == nil else { return }
        do {
            guard let saved = try ServerSession.load() else { return }
            let connection = try BookDockServer(saved: saved)
            try activate(connection)
            isRestoringSession = false
            restoringPersonalLibraryTitle = nil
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

    func resetLocalProfile() {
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
        let goalsRevision = readingGoalsWriteRevision
        let updated = try await connection.updateProfilePreferences(
            isPublic: isPublic,
            showPublicStats: showPublicStats,
            showPublicShowcase: showPublicShowcase,
            showPublicActivity: showPublicActivity
        )
        if server === connection, connection.account == account {
            applyServerPreferences(updated, readingGoalsRevision: goalsRevision)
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

    func resetAccountState() {
        cancelReaderOpen()
        if case .server? = publication?.content { publication = nil }
        CoverImageCache.shared.cancelAll()
        ReaderWebViewWarmup.resetSession()
        self.loginRefreshTask?.cancel()
        self.loginRefreshTask = nil
        self.readerPrefetchTask?.cancel()
        self.readerPrefetchTask = nil
        self.clearAllUploadStates()
        if let account = self.server?.account {
            ArchiveSnapshotCache.shared.clear(for: account)
            CatalogSync.shared.discardVisibility(for: account)
        } else if let baseURL = self.server?.baseURL, let id = self.activeAccount?.id {
            let account = ServerAccount(instance: baseURL, id: id)
            ArchiveSnapshotCache.shared.clear(for: account)
            CatalogSync.shared.discardVisibility(for: account)
        }
        self.server?.clearSessionReads()
        self.remoteStore?.stop()
        self.filterTask?.cancel()
        self.catalogRequest = nil
        self.serverBookListing = .none
        self.loadedDirectoryID = nil
        self.refreshing = false
        self.catalogHomeRequest = nil
        self.catalogLoadError = nil
        self.directoryLoadError = nil
        self.shelvesLoadError = nil
        self.catalogAccessDenied = false
        self.trashLoadError = nil
        self.trashRequest = nil
        self.remoteStore = nil
        self.downloadedBooks = []
        self.cachedServerBooks = []
        self.catalogReadingProgress = [:]
        self.server = nil
        self.serverBooks = []
        self.privateLibrary = nil
        self.restoringPersonalLibraryTitle = nil
        self.sharedLibraries = []
        self.shelves = []
        self.catalogShelvesLoaded = false
        self.cachedCatalogVisibility = nil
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
        self.serverSupportsReadingGoals = nil
        self.serverPreferences = nil
        self.serverRecentBooks = []
        self.recentReadingRequest = nil
        self.recentReadingRefresh = nil
        self.catalogRefresh = nil
        self.serverReadingSummary = nil
        self.yearFinishedBooks = nil
        self.yearFinishedBooksYear = nil
        self.serverArchiveBooks = []
        self.archiveRefreshID = nil
        self.archiveRefreshing = false
        self.archiveHasSnapshot = false
        self.archiveDailyWeek = nil
        self.archiveRemoteDaily = []
        self.recentDailyReading = []
        self.archiveOfflineFallback = false
        self.archiveLoadError = nil
        self.archiveStatsCache.invalidateAll(discard: true)
        self.archiveBookDetailCache.invalidateAll(discard: true)
        self.archiveChaptersCache.invalidateAll(discard: true)
        self.recentlyDeleted = self.recentlyDeleted.filter(\.isDevice)
        try? self.reloadDeviceCatalog()
        try? self.refreshReadingSummary()
        self.scheduleWidgetSnapshotSync(immediate: true)
    }

    func openBook(_ item: LibraryBookItem, transitionSourceID: String? = nil) {
        readerTransitionSourceID = transitionSourceID
        openBook(item, archiveMark: nil)
    }

    func resolveServerBookItem(
        bookVersionID: String,
        workTitle: String? = nil,
        sharedLibraryID: String? = nil,
        sharedLibraryBookID: String? = nil
    ) -> LibraryBookItem {
        if let existing = serverBooks.first(where: { $0.id == bookVersionID })
            ?? serverRecentBooks.first(where: { $0.id == bookVersionID })
            ?? downloadedBooks.first(where: { $0.id == bookVersionID }) {
            let downloaded = downloadedBooks.contains { $0.id == existing.id }
            return .server(applyingCatalogProgress(to: existing), downloaded: downloaded)
        }
        if let sharedLibraryID, let sharedLibraryBookID,
           let existing = visibleBooks.first(where: {
               $0.serverBook?.sharedLibraryId == sharedLibraryID && $0.serverBook?.sharedLibraryBookId == sharedLibraryBookID
           }) {
            return existing
        }
        let stub = ServerBook(
            id: bookVersionID,
            title: workTitle?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false ? (workTitle ?? "") : "",
            format: "epub",
            revisionId: nil,
            size: nil,
            sharedLibraryId: sharedLibraryID,
            sharedLibraryBookId: sharedLibraryBookID
        )
        return .server(stub, downloaded: downloadedBooks.contains { $0.id == bookVersionID })
    }

    func openServerBook(
        bookVersionID: String,
        workTitle: String? = nil,
        sharedLibraryID: String? = nil,
        sharedLibraryBookID: String? = nil,
        mark: ReaderMark
    ) {
        let item = resolveServerBookItem(
            bookVersionID: bookVersionID,
            workTitle: workTitle,
            sharedLibraryID: sharedLibraryID,
            sharedLibraryBookID: sharedLibraryBookID
        )
        openBook(item, archiveMark: ArchiveMarkItem(from: mark))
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
            openingBook = book
            readerOpenTask = Task {
                defer {
                    if !Task.isCancelled {
                        openingBook = nil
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
                    guard self.server === server, self.remoteStore === remoteStore else { throw CancellationError() }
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

    func scheduleTopRecentPrefetch(using connection: BookDockServer) {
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

    func cancelReaderOpen() {
        readerOpenTask?.cancel()
        readerOpenTask = nil
        openingBook = nil
    }

    func dismissReader() {
        cancelReaderOpen()
        if let publication { PublicationReader.allowParkingOnClose(publication.id) }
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
        guard !busy, !isUploadingFile(file) else { return }
        importingDeviceBook = true
        Task {
            defer { importingDeviceBook = false }
            await runBusy {
                let pub = try await BackgroundTaskGuard.run(name: "BookDock.DeviceImport") {
                    try await DevicePublicationImport.importFile(file, normalizeTitle: self.normalizeTitle)
                }
                try self.finishIncomingFile(file)
                self.reloadDeviceBooks()
                self.open(pub)
            }
        }
    }

    func uploadFileToServer(_ file: URL, allowCorresponding: Bool = false) {
        guard !isUploadingFile(file), let connection = server, let account = connection.account else { return }
        let uploadID = "file:\(UUID().uuidString)"
        beginUploadState(id: uploadID, files: [file])
        let task = Task { [weak self] in
            guard let self else { return }
            do {
                try await BackgroundTaskGuard.run(name: "BookDock.ServerUpload") {
                    try await self.performUpload(
                        file,
                        to: connection,
                        account: account,
                        allowCorresponding: allowCorresponding,
                        uploadID: uploadID
                    )
                }
                if self.server === connection, connection.account == account {
                    self.finishUploadState(id: uploadID, showCompleted: true)
                } else {
                    self.finishUploadState(id: uploadID, showCompleted: false)
                }
            } catch is CancellationError {
                self.finishUploadState(id: uploadID, showCompleted: false)
            } catch let error as URLError where error.code == .cancelled {
                self.finishUploadState(id: uploadID, showCompleted: false)
            } catch {
                self.finishUploadState(id: uploadID, showCompleted: false)
                if self.server === connection, connection.account == account {
                    self.showError(error)
                }
            }
        }
        uploadTasks[uploadID] = task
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
            guard !isUploadingFile(file) else { return }
            guard let connection = server, let account = connection.account else {
                showError(ServerError.status(401))
                return
            }
            let uploadID = "file:\(UUID().uuidString)"
            beginUploadState(id: uploadID, files: [file])
            let task = Task { [weak self] in
                guard let self else { return }
                do {
                    let staged: URL
                    if self.incomingBooks.contains(where: { $0.file == file }) {
                        staged = file
                    } else {
                        staged = try await Task.detached(priority: .userInitiated) { try IncomingBookImport.receive(file) }.value
                        self.activeUploads[uploadID]?.files.insert(staged)
                        try self.reloadIncomingBooks()
                    }
                    try Task.checkCancellation()
                    guard self.server === connection, connection.account == account, self.allowsServerUpload else {
                        throw ServerError.status(403)
                    }
                    try await BackgroundTaskGuard.run(name: "BookDock.ServerUpload") {
                        try await self.performUpload(
                            staged,
                            to: connection,
                            account: account,
                            allowCorresponding: false,
                            uploadID: uploadID
                        )
                    }
                    if self.server === connection, connection.account == account {
                        self.finishUploadState(id: uploadID, showCompleted: true)
                    } else {
                        self.finishUploadState(id: uploadID, showCompleted: false)
                    }
                } catch is CancellationError {
                    self.finishUploadState(id: uploadID, showCompleted: false)
                } catch let error as URLError where error.code == .cancelled {
                    self.finishUploadState(id: uploadID, showCompleted: false)
                } catch {
                    self.finishUploadState(id: uploadID, showCompleted: false)
                    if self.server === connection, connection.account == account {
                        self.showError(error)
                    }
                }
            }
            uploadTasks[uploadID] = task
        }
    }

    func discardIncomingBook(_ incoming: IncomingBookImport) throws {
        try incoming.remove()
        try reloadIncomingBooks()
    }

    func finishIncomingFile(_ file: URL) throws {
        if let incoming = incomingBooks.first(where: { $0.file == file }) { try discardIncomingBook(incoming) }
    }

    func refreshDeviceTrash() throws {
        recentlyDeleted = recentlyDeleted.filter { !$0.isDevice }
            + (try DeviceLibrary.maintainTrash()).map { .device($0, readStatus: .idle) }
    }

    func refreshRecentlyDeleted() async throws {
        let request = UUID()
        trashRequest = request
        defer { if trashRequest == request { trashRequest = nil } }
        let connection = server
        let account = connection?.account
        func isCurrent() -> Bool {
            trashRequest == request && server === connection && connection?.account == account && !Task.isCancelled
        }
        do {
            try refreshDeviceTrash()
            deviceTrashLoadError = nil
        } catch {
            deviceTrashLoadError = BookDockServer.userFacingMessage(for: error)
            throw error
        }
        do {
            let deleted = try await connection?.books(trash: true) ?? []
            guard isCurrent() else { return }
            recentlyDeleted = recentlyDeleted.filter(\.isDevice) + deleted.map { .server($0, downloaded: false) }
            trashLoadError = nil
        } catch {
            guard isCurrent(), !BookDockServer.isCancellation(error) else { return }
            let serverError = error as? ServerError
            if serverError?.code == "TRASH_DISABLED" || [401, 403, 404].contains(serverError?.httpStatus ?? 0) {
                recentlyDeleted = recentlyDeleted.filter(\.isDevice)
            }
            if serverError?.code == "TRASH_DISABLED" {
                trashLoadError = nil
                return
            }
            trashLoadError = BookDockServer.userFacingMessage(for: error)
            throw error
        }
    }

    func moveToTrash(_ item: LibraryBookItem, deleteReadingData: Bool = false, undoManager: UndoManager? = nil) async throws {
        switch item {
        case .device(let book, _):
            try DeviceLibrary.trash(book.id, retentionDays: trashAutoCleanDays, deleteReadingData: deleteReadingData)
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
            guard let connection = server, let account = connection.account, activeLibrary == nil,
                  book.sharedLibraryId == nil else { throw ServerError.status(403) }
            let receipt: CatalogUndo?
            if book.kind == "shared" {
                try await connection.removeCollectedBook(book.id, deleteReadingData: deleteReadingData)
                receipt = nil
            } else {
                receipt = try await connection.moveToTrash(book.id, deleteReadingData: deleteReadingData)
            }
            guard server === connection, connection.account == account else { return }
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
            connection.invalidateBookDetailCache(for: book.id, discard: true)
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

    func emptyTrash(_ targets: [LibraryBookItem]) async -> CatalogCommands.BatchReceipt {
        var result = CatalogCommands.BatchReceipt()
        let connection = server
        let account = connection?.account
        let store = remoteStore
        for item in targets {
            do {
                guard let deletedAt = item.deletedAt else { throw ReaderServiceError.unavailable }
                switch item {
                case .device(let book, _):
                    try DeviceLibrary.purge(book.id, expectedDeletedAt: deletedAt)
                case .server(let book, _):
                    guard let connection, let account, server === connection, connection.account == account else {
                        throw ServerError.status(403)
                    }
                    try await connection.purgeBook(book.id, expectedDeletedAt: deletedAt)
                    try? await store?.removeDownload(book.id)
                }
                result.succeeded.append(item.id)
            } catch {
                result.issues.append(.init(id: item.id, error: error))
            }
        }
        let removed = Set(result.succeeded)
        recentlyDeleted.removeAll { removed.contains($0.id) && ($0.isDevice || (server === connection && connection?.account == account)) }
        if server === connection, connection?.account == account {
            try? refreshDownloads()
            try? await refreshCachedServerBooks()
            try? await refreshRecentlyDeleted()
        } else {
            try? refreshDeviceTrash()
        }
        return result
    }

    func editDeviceBookMetadata(_ id: UUID, title: String, authors: [String]) throws {
        try DeviceLibrary.editMetadata(id, title: title, authors: authors)
        reloadDeviceBooks()
    }

    func confirmCorrespondingUpload(_ upload: CorrespondingUpload) {
        guard server === upload.connection else { alertMessage = ServerError.status(403).localizedDescription; return }
        uploadFileToServer(upload.file, allowCorresponding: true)
    }

    func flushPendingSync(retryOrdersNow: Bool = false) async -> Bool {
        guard let server else { return false }
        ReadingOrderSync.shared.resume(on: server, immediately: retryOrdersNow)
        guard let remoteStore else { return false }
        let prior = remoteStore.automaticReceiptCount
        try? await remoteStore.flush(using: server)
        return self.server === server && self.remoteStore === remoteStore && remoteStore.automaticReceiptCount != prior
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
            }
        }
        scheduleWidgetSnapshotSync(immediate: true)
    }

    func open(_ book: ReadingPublication) {
        temporaryDirectory = book.temporaryDirectory
        publication = book
    }

    func performUpload(_ file: URL, to connection: BookDockServer, account: ServerAccount? = nil,
                       allowCorresponding: Bool, uploadID: String? = nil) async throws {
        let expectedAccount = account ?? connection.account
        guard server === connection, connection.account == expectedAccount else { throw CancellationError() }
        let result = try await connection.upload(file, allowCorresponding: allowCorresponding) { [weak self] progress in
            guard let uploadID else { return }
            Task { @MainActor [weak self] in
                self?.updateUploadProgress(id: uploadID, progress: progress, connection: connection, account: expectedAccount)
            }
        }
        try Task.checkCancellation()
        guard server === connection, connection.account == expectedAccount else { return }
        if let matching = result.corresponding {
            correspondingUpload = CorrespondingUpload(connection: connection, file: file, title: matching.title)
            return
        }
        try finishIncomingFile(file)
        try await reloadActiveContext(using: connection)
        guard server === connection, connection.account == expectedAccount else { return }
        if result.duplicated {
            showToast(.info, bookDockText("服务器已有相同文件：\(result.data.title)"))
        } else {
            highlightLibraryBook(id: "server:\(result.data.id)")
            showToast(.success, bookDockText("已上传《\(result.data.title)》"))
        }
    }

    func beginUploadState(id: String, deviceBookID: UUID? = nil, files: Set<URL> = []) {
        uploadVisibilityTasks[id]?.cancel()
        activeUploads[id] = ActiveUpload(
            id: id,
            deviceBookID: deviceBookID,
            progress: UploadTransferProgress(phase: .preparing),
            files: files
        )
        // Delay showing indicators so near-instant transfers do not flash.
        uploadVisibilityTasks[id] = Task { [weak self] in
            do {
                try await Task.sleep(for: .milliseconds(260))
                try Task.checkCancellation()
            } catch {
                return
            }
            guard let self, var current = self.activeUploads[id] else { return }
            current.isVisible = true
            self.activeUploads[id] = current
            self.uploadVisibilityTasks[id] = nil
        }
    }

    func updateUploadProgress(id: String, progress: UploadTransferProgress,
                              connection: BookDockServer, account: ServerAccount?) {
        guard server === connection, connection.account == account,
              var current = activeUploads[id], current.progress.phase != .completed,
              current.progress != progress else { return }
        current.progress = progress
        activeUploads[id] = current
    }

    func finishUploadState(id: String, showCompleted: Bool) {
        uploadTasks[id] = nil
        uploadVisibilityTasks[id]?.cancel()
        uploadVisibilityTasks[id] = nil
        guard var current = activeUploads[id] else { return }
        if showCompleted && current.isVisible {
            current.progress = UploadTransferProgress(phase: .completed)
            current.files.removeAll()
            activeUploads[id] = current
            Task { [weak self] in
                try? await Task.sleep(for: .milliseconds(550))
                guard let self, self.activeUploads[id]?.progress.phase == .completed else { return }
                self.activeUploads.removeValue(forKey: id)
            }
        } else {
            activeUploads.removeValue(forKey: id)
        }
    }

    func cancelUpload(id: String) {
        guard let current = activeUploads[id], current.canCancel else { return }
        uploadTasks[id]?.cancel()
        finishUploadState(id: id, showCompleted: false)
    }

    func cancelMigration(for deviceBookID: UUID) {
        guard let upload = activeMigration(for: deviceBookID) else { return }
        cancelUpload(id: upload.id)
    }

    func clearAllUploadStates() {
        for task in uploadTasks.values { task.cancel() }
        uploadTasks.removeAll()
        for task in uploadVisibilityTasks.values { task.cancel() }
        uploadVisibilityTasks.removeAll()
        activeUploads.removeAll()
        highlightClearTask?.cancel()
        highlightClearTask = nil
        highlightedBookID = nil
    }

    func highlightLibraryBook(id: String) {
        highlightClearTask?.cancel()
        highlightedBookID = id
        highlightClearTask = Task { [weak self] in
            do {
                try await Task.sleep(for: .milliseconds(1500))
                try Task.checkCancellation()
            } catch {
                return
            }
            guard let self, self.highlightedBookID == id else { return }
            self.highlightedBookID = nil
            self.highlightClearTask = nil
        }
    }

    struct CachedLibraries: Codable {
        let privateLibrary: ServerLibrary?
        let sharedLibraries: [ServerLibrary]
    }

    func librariesCacheKey(for account: ServerAccount?) -> String? {
        guard let account else { return nil }
        return "bookdock.libraries." + ReadingContent.hash([account.instance.absoluteString, account.id])
    }

    func cachedLibraries(for account: ServerAccount?) -> CachedLibraries? {
        guard let key = librariesCacheKey(for: account),
              let data = UserDefaults.standard.data(forKey: key) else { return nil }
        return try? JSONDecoder().decode(CachedLibraries.self, from: data)
    }

    func cacheLibraries(for account: ServerAccount?) {
        if let key = librariesCacheKey(for: account),
           let data = try? JSONEncoder().encode(CachedLibraries(privateLibrary: privateLibrary, sharedLibraries: sharedLibraries)) {
            UserDefaults.standard.set(data, forKey: key)
        }
    }

    func restoreArchiveSnapshot(for account: ServerAccount) {
        guard let snapshot = ArchiveSnapshotCache.shared.load(for: account) else {
            archiveHasSnapshot = false
            return
        }
        serverRecentBooks = snapshot.recentBooks
        serverReadingSummary = snapshot.readingSummary
        serverArchiveBooks = snapshot.archiveBooks
        archiveRemoteDaily = snapshot.remoteDaily
        archiveDailyWeek = snapshot.dailyWeek
        yearFinishedBooks = snapshot.yearFinishedBooks
        yearFinishedBooksYear = snapshot.yearFinishedBooksYear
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

    func persistArchiveSnapshot(for account: ServerAccount?) {
        guard let account else { return }
        let snapshot = ArchiveHomeSnapshot(
            recentBooks: serverRecentBooks,
            readingSummary: serverReadingSummary,
            archiveBooks: serverArchiveBooks,
            remoteDaily: archiveRemoteDaily,
            dailyWeek: archiveDailyWeek,
            yearFinishedBooks: yearFinishedBooks,
            yearFinishedBooksYear: yearFinishedBooksYear
        )
        ArchiveSnapshotCache.shared.save(snapshot, for: account)
        scheduleWidgetSnapshotSync()
    }

    func activate(_ connection: BookDockServer) throws {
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
        cachedCatalogVisibility = nil
        catalogLoadError = nil
        catalogAccessDenied = false
        trashLoadError = nil
        trashRequest = nil
        let readingStore = RemoteReadingStore(account: account)
        catalogReadingProgress = [:]
        readingStore.onCatalogProgressChanged = { [weak self, weak readingStore] bookID, progress in
            guard let self, let readingStore, self.remoteStore === readingStore else { return }
            if self.catalogReadingProgress[bookID] != progress {
                self.catalogReadingProgress[bookID] = progress
                self.catalogReadingChanges &+= 1
            }
        }
        readingStore.onUserNotesRejected = { [weak self] count in
            self?.showToast(
                .warning,
                String(format: bookDockText("有 %lld 条离线笔记因书籍版本或权限变更未能同步"), Int64(count))
            )
        }
        remoteStore = readingStore
        server = connection
        if let key = serverSettingsKey, let data = UserDefaults.standard.data(forKey: key) {
            let cached = try? JSONDecoder().decode(BookDockServer.Preferences.self, from: data)
            let cachedSupport = serverReadingGoalsSupportKey.flatMap { UserDefaults.standard.object(forKey: $0) as? Bool }
            if cached?.readingGoals != nil {
                serverSupportsReadingGoals = true
            } else if cached != nil, cachedSupport == false {
                serverSupportsReadingGoals = false
            } else {
                serverSupportsReadingGoals = nil
            }
            serverPreferences = cached
        } else {
            serverPreferences = nil
            serverSupportsReadingGoals = nil
        }
        if let key = instanceCacheKey, let data = UserDefaults.standard.data(forKey: key) {
            instance = try? JSONDecoder().decode(BookDockServer.Instance.self, from: data)
        } else {
            instance = nil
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
        if let cached = cachedLibraries(for: account) {
            privateLibrary = cached.privateLibrary
            sharedLibraries = cached.sharedLibraries
            if activeLibrary == nil, let privateID = cached.privateLibrary?.id {
                restoreCatalogDirectory(for: privateID, account: account)
                if let entries = try? CatalogSync.shared.entries(for: privateID, account: account) {
                    serverBooks = projectCatalogMirror(entries, libraryID: privateID, isPersonal: true)
                    serverBookListing = .mirror
                }
            }
        }
        restoreArchiveSnapshot(for: account)
        try refreshDownloads()
        Task { try? await refreshCachedServerBooks() }
    }

    func refreshDownloads() throws {
        let catalog = try remoteStore?.catalogState()
        downloadedBooks = catalog?.downloads ?? []
        catalogReadingProgress = catalog?.progress ?? [:]
    }

    func refreshCachedServerBooks() async throws {
        guard let remoteStore else { return }
        let books = try await remoteStore.cachedBooks()
        guard self.remoteStore === remoteStore else { return }
        cachedServerBooks = books
    }

    func runBusy(_ operation: @escaping () async throws -> Void) async {
        guard !busy else { return }
        busy = true
        defer { busy = false }
        do { try await operation() }
        catch { alertMessage = BookDockServer.userFacingMessage(for: error) }
    }
}

protocol DirectoryEntry {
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
        model.yearFinishedBooks = 8
        model.yearFinishedBooksYear = AppModel.currentYearRange().year
        model.appPreferences.readingGoals = ReadingGoalsConfig(
            dailyMinutes: 30,
            weeklyMinutes: 240,
            yearlyBooks: 24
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

    func checkDirectoryScope(_ scope: DirectoryManagementScope) throws {
        guard server === scope.connection, server?.account == scope.account,
              (activeLibrary?.id ?? privateLibrary?.id) == scope.libraryID, sourceFilter == scope.source,
              !viewingRecentlyDeleted else { throw CancellationError() }
    }

    func allDeviceDirectoryRows() throws -> DeviceCatalogStore.Projection {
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

    func refreshDirectoryManagement(_ scope: DirectoryManagementScope) async throws {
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

    func reconcileDirectorySelection() {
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
            if let account = server?.account {
                ArchiveSnapshotCache.shared.clear(for: account)
            }
            serverArchiveBooks = []
            serverReadingSummary = nil
            readingSummary = nil
            archiveRemoteDaily = []
            archiveDailyWeek = nil
            yearFinishedBooks = nil
            yearFinishedBooksYear = nil
            archiveHasSnapshot = false
            let week = Self.currentWeekRange()
            recentDailyReading = localDailyReading(from: week.from, to: week.to)
        }
        archiveStatsCache.invalidateAll(discard: true)
        archiveRevision += 1
        try? refreshReadingSummary()
        applyFilters(refreshVisibility: true)
        Task { await refreshArchive(includeRecentReading: true) }
    }

    func updateBookVisibility(_ item: LibraryBookItem, pinned: Bool? = nil, hidden: Bool? = nil) async throws {
        guard pinned != nil || hidden != nil else { return }
        if let book = item.deviceBook {
            try DeviceLibrary.updateVisibility(book.id, pinned: pinned, hidden: hidden)
            reloadDeviceBooks()
            if hidden != nil {
                archiveStatsCache.invalidateAll(discard: true)
                archiveRevision += 1
                try? refreshReadingSummary()
            }
        } else if let book = item.serverBook, let server, book.sharedLibraryId == nil {
            let updated = try await server.updateBookVisibility(book.id, pinned: pinned, hidden: hidden)
            guard self.server === server else { return }
            replaceServerBook(updated)
            applyFilters()
            if hidden != nil {
                if let account = server.account {
                    ArchiveSnapshotCache.shared.clear(for: account)
                }
                archiveStatsCache.invalidateAll(discard: true)
                archiveRevision += 1
                Task { await refreshArchive(includeRecentReading: true) }
            }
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
            if let index = shelves.firstIndex(where: { $0.id == shelf.id }) {
                if let pinned { shelves[index].pinned = pinned }
                if let hidden { shelves[index].hidden = hidden }
                cacheCatalogVisibility()
                try reloadDeviceCatalog()
            }
            let reloaded = try await server.shelves(showHidden: true)
            guard self.server === server else { return }
            shelves = reloaded
            catalogShelvesLoaded = true
            cacheCatalogVisibility()
            if selectedShelf?.id == shelf.id { selectedShelf = updated }
        }
        if !showsHiddenBooks && hidden == true && selectedShelf?.id == shelf.id { selectedShelf = nil }
        try reloadDeviceCatalog()
        applyFilters()
        if hidden != nil {
            if let account = server?.account {
                ArchiveSnapshotCache.shared.clear(for: account)
            }
            archiveStatsCache.invalidateAll(discard: true)
            archiveRevision += 1
            try? refreshReadingSummary()
            Task { await refreshArchive(includeRecentReading: true) }
        }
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
        if case .trash(let deleteReadingData) = action { return await deleteSelection(items, deleteReadingData: deleteReadingData) }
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

    func deleteSelection(_ items: [LibraryBookItem], deleteReadingData: Bool = false) async -> CatalogCommands.BatchReceipt {
        var result = CatalogCommands.BatchReceipt()
        let connection = server
        let account = connection?.account
        let privateBooks = items.compactMap(\.serverBook).filter { $0.sharedLibraryId == nil }
        let ordinary = privateBooks.filter { $0.kind != "shared" }
        for item in items {
            guard let book = item.deviceBook, result.expectedDeletedAt[book.id] == nil else { continue }
            do {
                result.expectedDeletedAt[book.id] = try DeviceLibrary.trash(book.id, retentionDays: trashAutoCleanDays, deleteReadingData: deleteReadingData)
                result.succeeded.append(item.id)
            } catch { result.issues.append(.init(id: item.id, error: error)) }
        }
        for start in stride(from: 0, to: ordinary.count, by: 2_000) {
            let part = ordinary[start..<min(start + 2_000, ordinary.count)]
            do {
                guard let connection, let account, self.server === connection, connection.account == account else {
                    throw ServerError.status(401)
                }
                let response = try await connection.trashBooks(ids: part.map(\.id), deleteReadingData: deleteReadingData)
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
                try await connection.removeCollectedBook(book.id, deleteReadingData: deleteReadingData)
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
        guard let connection = server, let account = connection.account else { throw ServerError.status(401) }
        guard activeMigration(for: id) == nil else { throw ReaderServiceError.busy }
        let uploadID = "device:\(UUID().uuidString)"
        beginUploadState(id: uploadID, deviceBookID: id)
        let task = Task<BookTransfer.Result, Error> { [weak self] in
            try await BookTransfer.shared.migrate(id, server: connection, removeDeviceCopy: removeDeviceCopy) { [weak self] progress in
                Task { @MainActor [weak self] in
                    self?.updateUploadProgress(id: uploadID, progress: progress, connection: connection, account: account)
                }
            }
        }
        uploadTasks[uploadID] = Task {
            await withTaskCancellationHandler {
                _ = try? await task.value
            } onCancel: {
                task.cancel()
            }
        }
        do {
            let result = try await withTaskCancellationHandler {
                try await task.value
            } onCancel: {
                task.cancel()
            }
            guard activeUploads[uploadID] != nil, server === connection, connection.account == account else {
                throw CancellationError()
            }
            finishUploadState(id: uploadID, showCompleted: true)
            reloadDeviceBooks()
            highlightLibraryBook(id: "server:\(result.serverBook.id)")
            applyFilters()
            return result
        } catch {
            let isCurrent = activeUploads[uploadID] != nil && server === connection && connection.account == account
            finishUploadState(id: uploadID, showCompleted: false)
            guard isCurrent else { throw CancellationError() }
            throw error
        }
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

    func projectCatalogMirror(
        _ entries: [CatalogSyncEntry],
        libraryID: String,
        isPersonal: Bool,
        includeAllVersions: Bool = false
    ) -> [ServerBook] {
        let previous = (serverBooks + serverRecentBooks).reduce(into: [String: ServerBook]()) { books, book in
            if books[book.id] == nil { books[book.id] = book }
        }
        let readable = entries.filter { ["epub", "txt"].contains($0.sourceFormat) }
        let selected = includeAllVersions ? readable : Dictionary(grouping: readable, by: \.libraryBookId).values.compactMap { versions in
            versions.first(where: { $0.id == $0.defaultVersionLinkId }) ?? versions.first
        }
        return selected.map {
            $0.serverBook(libraryID: libraryID, isPersonal: isPersonal, previous: previous[$0.bookVersionId])
        }
    }
}
