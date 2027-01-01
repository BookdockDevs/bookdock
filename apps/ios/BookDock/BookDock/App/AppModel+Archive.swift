import Foundation

extension AppModel {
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
        deviceTimerExpiry = records.compactMap { $0.nextTimerExpiry }.min()
        let today = Self.today
        let local = try DeviceReadingStatistics.summary(statisticsBooks, today: today)
        readingSummary = try deviceCatalog.mergeReadingSummary(remote: serverReadingSummary, device: local)
        scheduleWidgetSnapshotSync()
    }

    func archiveEntry(from item: BookDockServer.ServerArchiveBook) -> ArchiveBookEntry {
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

    func hiddenServerArchiveBookIDs() -> Set<String> {
        guard !showsHiddenBooks else { return [] }
        let lookup = makePrivateHiddenServerLookup()
        var hidden = Set<String>()
        if let account = server?.account, let privateID = privateLibrary?.id,
           let entries = try? CatalogSync.shared.entries(for: privateID, account: account) {
            for entry in entries where lookup.isHidden(entry) {
                hidden.insert(entry.bookVersionId)
            }
        }
        for book in serverBooks where book.sharedLibraryId == nil && lookup.isHidden(book) {
            hidden.insert(book.id)
        }
        for book in downloadedBooks where book.sharedLibraryId == nil && lookup.isHidden(book) {
            hidden.insert(book.id)
        }
        for cached in cachedServerBooks where cached.book.sharedLibraryId == nil && lookup.isHidden(cached.book) {
            hidden.insert(cached.book.id)
        }
        return hidden
    }

    var archiveBooks: [ArchiveBookEntry] {
        let hiddenIDs = hiddenServerArchiveBookIDs()
        let remote = serverArchiveBooks
            .filter { !hiddenIDs.contains($0.bookVersionId) }
            .map(archiveEntry(from:))
        return (deviceArchiveEntries + remote).sorted {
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
        let includeHidden = showsHiddenBooks
        let items = try await connection.archiveBooks(matching: query, showHidden: includeHidden)
        guard server === connection, showsHiddenBooks == includeHidden, !Task.isCancelled else { throw CancellationError() }
        let hiddenIDs = hiddenServerArchiveBookIDs()
        return items
            .filter { !hiddenIDs.contains($0.bookVersionId) }
            .map(archiveEntry(from:))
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
                return .server(applyingCatalogProgress(to: book), downloaded: downloaded)
            }
            if let offline = downloadedBooks.first(where: { $0.id == serverID }) {
                return .server(applyingCatalogProgress(to: offline), downloaded: true)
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

    func refreshArchive(includeRecentReading: Bool = true, userInitiated: Bool = false) async {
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
            await refreshYearFinishedBooks()
            archiveHasSnapshot = true
            archiveOfflineFallback = false
            archiveLoadError = nil
            if localDaily != previousLocalDaily {
                archiveRevision += 1
                archiveStatsCache.invalidateAll(discard: false)
                archiveBookDetailCache.invalidateAll(discard: false)
            }
            return
        }
        let account = connection.account
        let includeHidden = showsHiddenBooks
        if archiveDailyWeek != weekRange.from { recentDailyReading = localDaily }
        func isCurrent() -> Bool {
            !Task.isCancelled && archiveRefreshID == requestID && server === connection
                && connection.account == account && showsHiddenBooks == includeHidden
        }

        let goalsRevision = readingGoalsWriteRevision
        async let home: Void? = try? refreshReadingHome(includeRecentReading: includeRecentReading)
        async let preferences: BookDockServer.Preferences? = try? connection.preferences(settingsRevision: goalsRevision)
        async let yearlyFinished: Void = refreshYearFinishedBooks()
        async let books = connection.archiveBooks(showHidden: includeHidden)
        async let daily = connection.readingDaily(from: weekRange.from, to: weekRange.to, showHidden: includeHidden)
        var offline = false
        var accessDenied = false
        var complete = true
        var loadFailure: Error?
        var transportFailure: Error?
        do {
            let fetched = try await books
            guard isCurrent() else { return }
            serverArchiveBooks = fetched
        } catch {
            guard isCurrent(), !BookDockServer.isCancellation(error) else { return }
            complete = false
            if (error as? ServerError)?.deniesAccess == true {
                serverArchiveBooks = []
                accessDenied = true
                loadFailure = error
            } else if BookDockServer.isTransportFailure(error) {
                offline = true
                if transportFailure == nil { transportFailure = error }
            } else {
                loadFailure = error
            }
        }
        do {
            let fetched = try await daily
            guard isCurrent() else { return }
            archiveRemoteDaily = fetched
            archiveDailyWeek = weekRange.from
        } catch {
            guard isCurrent(), !BookDockServer.isCancellation(error) else { return }
            complete = false
            if (error as? ServerError)?.deniesAccess == true {
                archiveRemoteDaily = []
                archiveDailyWeek = nil
                accessDenied = true
                loadFailure = error
            } else if BookDockServer.isTransportFailure(error) {
                offline = true
                if transportFailure == nil { transportFailure = error }
            } else if loadFailure == nil {
                loadFailure = error
            }
        }
        let currentLocal = localDailyReading(from: weekRange.from, to: weekRange.to)
        if archiveDailyWeek == weekRange.from {
            if let merged = try? deviceCatalog.mergeDailyReading(remote: archiveRemoteDaily, device: currentLocal) {
                recentDailyReading = merged
            }
        } else {
            recentDailyReading = currentLocal
        }
        archiveOfflineFallback = offline && !accessDenied
        archiveLoadError = (loadFailure ?? transportFailure).map { BookDockServer.userFacingMessage(for: $0) }
        if userInitiated, (archiveHasSnapshot && !accessDenied || !archiveBooks.isEmpty || (readingSummary?.totalSeconds ?? 0) > 0),
           let failure = loadFailure ?? transportFailure {
            showError(failure)
        }
        if let fetchedPreferences = await preferences, isCurrent() {
            applyServerPreferences(fetchedPreferences, readingGoalsRevision: goalsRevision)
        }
        _ = await home
        await yearlyFinished
        guard isCurrent() else { return }
        if accessDenied, let account {
            ArchiveSnapshotCache.shared.clear(for: account)
            yearFinishedBooks = nil
            yearFinishedBooksYear = nil
            archiveHasSnapshot = false
            archiveRevision += 1
            archiveStatsCache.invalidateAll(discard: true)
            archiveBookDetailCache.invalidateAll(discard: true)
        } else {
            if complete {
                archiveHasSnapshot = true
                persistArchiveSnapshot(for: account)
            }
            let changed = serverArchiveBooks != previousServerBooks
                || archiveRemoteDaily != previousRemoteDaily
                || recentDailyReading != previousLocalDaily
            if changed {
                archiveRevision += 1
                archiveStatsCache.invalidateAll(discard: false)
                archiveBookDetailCache.invalidateAll(discard: false)
            }
        }
        scheduleWidgetSnapshotSync()
    }

    func archiveStatsCacheKey(from: String?, to: String?, includeYearlyHeatmap: Bool) -> String {
        let scope = server?.account.map { "\($0.instance.absoluteString)|\($0.id)" } ?? "local"
        return "\(scope)|\(from ?? "")|\(to ?? "")|\(includeYearlyHeatmap)|\(showsHiddenBooks)"
    }

    func cachedArchiveStats(from: String?, to: String?, includeYearlyHeatmap: Bool) -> ArchiveStatsSnapshot? {
        archiveStatsCache.cachedValue(for: archiveStatsCacheKey(from: from, to: to, includeYearlyHeatmap: includeYearlyHeatmap))
    }

    func loadArchiveStats(from: String?, to: String?, includeYearlyHeatmap: Bool, force: Bool = false) async throws -> ArchiveStatsSnapshot {
        let key = archiveStatsCacheKey(from: from, to: to, includeYearlyHeatmap: includeYearlyHeatmap)
        let connection = server
        let account = connection?.account
        let includeHidden = showsHiddenBooks
        return try await archiveStatsCache.read(for: key, force: force) {
            let today = Self.today
            let yearAgo = Self.dayString(daysOffset: -364)
            let local = try await self.localArchiveStats(from: from, to: to, yearFrom: includeYearlyHeatmap ? yearAgo : nil, today: today)
            guard self.server === connection, connection?.account == account, self.showsHiddenBooks == includeHidden else { throw CancellationError() }
            guard let connection else { return local }
            do {
                async let summaryTask = connection.readingSummary(today: today, from: from, to: to, showHidden: includeHidden)
                async let dailyTask = connection.readingDaily(from: from, to: to, includeMetrics: true, showHidden: includeHidden)
                async let hourlyTask = connection.readingHourly(from: from, to: to, showHidden: includeHidden)
                async let byBookTask = connection.readingByBook(from: from, to: to, showHidden: includeHidden)
                async let byCategoryTask = connection.readingByCategory(from: from, to: to, showHidden: includeHidden)
                async let byTagTask = connection.readingByTag(from: from, to: to, showHidden: includeHidden)
                async let yearlyTask: [BookDockServer.ReadingDailyItem] = includeYearlyHeatmap
                    ? connection.readingDaily(from: yearAgo, to: today, showHidden: includeHidden) : []
                let remote = try await ArchiveStatsSnapshot(summary: summaryTask, daily: dailyTask, yearlyDaily: yearlyTask,
                    hourly: hourlyTask, byBook: byBookTask, byCategory: byCategoryTask, byTag: byTagTask)
                guard self.server === connection, connection.account == account,
                      self.showsHiddenBooks == includeHidden, !Task.isCancelled else { throw CancellationError() }
                return try self.deviceCatalog.mergeReadingStats(remote: remote, device: local,
                    allTimeToday: from == nil && to == nil ? today : nil)
            } catch where BookDockServer.isTransportFailure(error) {
                guard self.server === connection, connection.account == account,
                      self.showsHiddenBooks == includeHidden, !Task.isCancelled else { throw CancellationError() }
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

    func localDailyReading(from: String?, to: String?) -> [BookDockServer.ReadingDailyItem] {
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

    func deviceBooksInArchive() throws -> [DeviceBook] {
        let all = try (DeviceBook.list(includeRemoved: true) + DeviceBook.list(deleted: true))
            .filter { $0.removeReadingData != true }
        guard !showsHiddenBooks else { return all }
        let liveIDs = Set(deviceBooks.map(\.id))
        return all.filter { book in
            if book.catalogRemoved == true || book.deletedAt != nil { return true }
            if book.hidden == true { return false }
            if liveIDs.contains(book.id) {
                return deviceTaxonomy.visibleIDs.contains(book.id.uuidString)
            }
            return true
        }
    }

    func deviceStatisticsBook(_ book: DeviceBook, _ records: ReaderDeviceRecords) -> DeviceReadingStatistics.Book {
        return .init(id: book.id.uuidString, title: book.title, author: book.authors?.first,
                     membership: deviceMembership(for: book), records: records,
                     undatedSeconds: records.undatedSeconds,
                     revision: book.content.revisionID, wordCount: DeviceReadingStatistics.contentWordCount(book))
    }

    func localArchiveStats(from: String?, to: String?, yearFrom: String?, today: String) async throws -> ArchiveStatsSnapshot {
        let books = (try? deviceBooksInArchive()) ?? deviceBooks
        let local = books.compactMap { book -> DeviceReadingStatistics.Book? in
            guard let records = try? DeviceReadingRecords(content: book.content).load() else { return nil }
            return deviceStatisticsBook(book, records)
        }
        let imported = ((try? DeviceHistoryImport.entries()) ?? []).map {
            DeviceReadingStatistics.Book(id: $0.id, title: $0.title, author: $0.author,
                                         records: $0.records, undatedSeconds: $0.durationSeconds)
        }
        return try await DeviceReadingStatistics.make(local + imported, from: from, to: to, yearFrom: yearFrom, today: today)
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

    func archiveBookCacheKey(for entry: ArchiveBookEntry) -> String {
        archiveBookCacheKey(id: entry.id, isDevice: entry.isDevice)
    }

    func archiveBookCacheKey(for book: LibraryBookItem) -> String {
        archiveBookCacheKey(id: book.id, isDevice: book.isDevice)
    }

    private func archiveBookCacheKey(id: String, isDevice: Bool) -> String {
        if isDevice { return "local|\(id)" }
        let scope = server?.account.map { "\($0.instance.absoluteString)|\($0.id)" } ?? "disconnected"
        return "\(scope)|\(id)"
    }

    func archiveChaptersCacheKey(for entry: ArchiveBookEntry) -> String {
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

    func fetchArchiveDetail(for entry: ArchiveBookEntry) async throws -> ArchiveBookDetailData {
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

    static func deviceHourlyDistribution(from sessions: [ReaderTime]) -> [BookDockServer.ReadingHourlyItem] {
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

    static var today: String {
        dayString(daysOffset: 0)
    }

    static func dayString(daysOffset: Int, from base: Date = .now) -> String {
        let target = Calendar.current.date(byAdding: .day, value: daysOffset, to: base) ?? base
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter.string(from: target)
    }

    var readingGoalSnapshot: ReadingGoalSnapshot {
        let weekSeconds = readingSummary?.weekSeconds ?? recentDailyReading.reduce(0) { $0 + $1.durationSeconds }
        let currentYear = Self.currentYearRange().year
        return ReadingGoalSnapshot(
            todaySeconds: readingSummary?.todaySeconds ?? 0,
            weekSeconds: weekSeconds,
            yearlyFinishedBooks: yearFinishedBooksYear == currentYear ? yearFinishedBooks : nil,
            currentStreak: readingSummary?.currentStreak ?? 0,
            goals: readingGoals,
            updatedAt: .now
        )
    }

    func refreshYearFinishedBooks() async {
        guard readingGoals.activeYearlyBooks != nil else { return }
        let year = Self.currentYearRange()
        let connection = server
        let account = connection?.account
        let includeHidden = showsHiddenBooks
        let localSnapshot = try? await localArchiveStats(from: year.from, to: year.to, yearFrom: nil, today: year.to)
        guard !Task.isCancelled, server === connection, connection?.account == account, showsHiddenBooks == includeHidden else { return }
        let localSummary = localSnapshot?.summary
        guard let connection else {
            if let count = localSummary?.scope?.finishedBooks {
                yearFinishedBooks = count
                yearFinishedBooksYear = year.year
            }
            return
        }
        do {
            let remote = try await connection.readingSummary(today: year.to, from: year.from, to: year.to, showHidden: includeHidden)
            guard !Task.isCancelled, server === connection, connection.account == account, showsHiddenBooks == includeHidden else { return }
            let merged: BookDockServer.ReadingSummary?
            if let localSummary {
                merged = try? deviceCatalog.mergeReadingSummary(remote: remote, device: localSummary)
            } else {
                merged = remote
            }
            if let count = merged?.scope?.finishedBooks ?? remote.scope?.finishedBooks {
                yearFinishedBooks = count
                yearFinishedBooksYear = year.year
                if archiveHasSnapshot {
                    persistArchiveSnapshot(for: account)
                }
            }
        } catch where BookDockServer.isTransportFailure(error) {
            guard !Task.isCancelled, server === connection, connection.account == account, showsHiddenBooks == includeHidden else { return }
            if yearFinishedBooksYear != year.year, let count = localSummary?.scope?.finishedBooks {
                yearFinishedBooks = count
                yearFinishedBooksYear = year.year
            }
        } catch {
            if (error as? ServerError)?.deniesAccess == true,
               !Task.isCancelled, server === connection, connection.account == account, showsHiddenBooks == includeHidden {
                yearFinishedBooks = nil
                yearFinishedBooksYear = nil
            }
        }
    }

    static func currentWeekRange(from base: Date = .now) -> (start: Date, from: String, to: String) {
        var cal = Calendar(identifier: .gregorian)
        cal.firstWeekday = 2
        let start = cal.dateInterval(of: .weekOfYear, for: base)?.start ?? cal.startOfDay(for: base)
        return (start, dayString(daysOffset: 0, from: start), dayString(daysOffset: 6, from: start))
    }

    static func currentYearRange(from base: Date = .now) -> (year: String, from: String, to: String) {
        let cal = Calendar(identifier: .gregorian)
        let year = cal.component(.year, from: base)
        return (String(year), "\(year)-01-01", dayString(daysOffset: 0, from: base))
    }
}
