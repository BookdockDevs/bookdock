import CryptoKit
import Foundation
import UIKit
import WidgetKit

extension AppModel {
    private static let statsWidgetKind = "BookDockStatsWidget"

    func scheduleWidgetSnapshotSync(immediate: Bool = false) {
        guard BookDockWidgetStore.sharedDirectory != nil else { return }
        widgetSyncTask?.cancel()
        widgetSyncTask = Task { [weak self] in
            if !immediate {
                do {
                    try await Task.sleep(for: .milliseconds(700))
                } catch {
                    return
                }
            }
            guard let self, !Task.isCancelled else { return }
            await self.publishWidgetSnapshot()
        }
    }

    private func publishWidgetSnapshot() async {
        guard BookDockWidgetStore.sharedDirectory != nil else { return }
        let now = Date()
        let connection = server
        let account = connection?.account
        let includeHidden = showsHiddenBooks

        // Build base snapshot data from current in-memory projections.
        let goalSnapshot = readingGoalSnapshot
        let weekDaily = recentDailyReading.map { WidgetDailyBar(date: $0.date, durationSeconds: $0.durationSeconds) }
        let weekDays = weekDaily.filter { $0.durationSeconds > 0 }.count
        let weekStats = WidgetStatsBucket(
            durationSeconds: goalSnapshot.weekSeconds,
            finishedBooks: nil,
            readingDays: weekDays,
            totalBooks: nil,
            totalWordsRead: nil,
            longestStreak: nil
        )
        let allTimeStats = WidgetStatsBucket(
            durationSeconds: readingSummary?.totalSeconds ?? 0,
            finishedBooks: readingSummary?.scope?.finishedBooks,
            readingDays: readingSummary?.totalDays,
            totalBooks: readingSummary?.totalBooks,
            totalWordsRead: readingSummary?.totalWordsRead,
            longestStreak: readingSummary?.longestStreak
        )

        // Check existing cache first; only fetch month/year scopes on demand if a stats widget is installed.
        let monthRange = Self.currentMonthRange(from: now)
        let yearRange = Self.currentYearRange(from: now)
        var monthStats = cachedWidgetStatsBucket(from: monthRange.from, to: monthRange.to)
        var yearStats = cachedWidgetStatsBucket(from: yearRange.from, to: yearRange.to)

        if monthStats == nil || yearStats == nil {
            let hasStatsWidget = await Self.hasInstalledWidget(kind: Self.statsWidgetKind)
            guard !Task.isCancelled, server === connection, connection?.account == account, showsHiddenBooks == includeHidden else { return }
            if hasStatsWidget {
                if monthStats == nil {
                    if let loaded = try? await loadArchiveStats(from: monthRange.from, to: monthRange.to, includeYearlyHeatmap: false),
                       let summary = loaded.summary {
                        monthStats = Self.widgetStatsBucket(from: summary)
                    }
                }
                if yearStats == nil {
                    if let loaded = try? await loadArchiveStats(from: yearRange.from, to: yearRange.to, includeYearlyHeatmap: false),
                       let summary = loaded.summary {
                        yearStats = Self.widgetStatsBucket(from: summary)
                    }
                }
                guard !Task.isCancelled, server === connection, connection?.account == account, showsHiddenBooks == includeHidden else { return }
            }
        }

        // Fill yearly finished books from yearStats if available and not yet populated.
        let resolvedYearlyFinished = goalSnapshot.yearlyFinishedBooks ?? yearStats?.finishedBooks

        // Resolve recent reading book + thumbnail + ambient color off the main actor.
        let topBook = recentBooks.first
        let recentBookSnapshot = await buildWidgetBookSnapshot(for: topBook, server: connection, account: account)
        guard !Task.isCancelled, server === connection, connection?.account == account, showsHiddenBooks == includeHidden else { return }

        let snapshot = WidgetSnapshot(
            updatedAt: now,
            goals: WidgetGoalSnapshot(
                todaySeconds: goalSnapshot.todaySeconds,
                weekSeconds: goalSnapshot.weekSeconds,
                yearlyFinishedBooks: resolvedYearlyFinished,
                currentStreak: goalSnapshot.currentStreak,
                goals: WidgetGoalsConfig(
                    dailyMinutes: goalSnapshot.goals.dailyMinutes,
                    weeklyMinutes: goalSnapshot.goals.weeklyMinutes,
                    yearlyBooks: goalSnapshot.goals.yearlyBooks
                )
            ),
            recentBook: recentBookSnapshot,
            weekStats: weekStats,
            monthStats: monthStats,
            yearStats: yearStats,
            allTimeStats: allTimeStats,
            recentDaily: weekDaily
        )

        let activeCovers: Set<String> = recentBookSnapshot?.coverFileName.map { [$0] } ?? []
        let changed = await Task.detached(priority: .utility) {
            BookDockWidgetStore.pruneUnusedCovers(keeping: activeCovers)
            return BookDockWidgetStore.save(snapshot)
        }.value

        if changed {
            WidgetCenter.shared.reloadAllTimelines()
        }
    }

    private func cachedWidgetStatsBucket(from: String, to: String) -> WidgetStatsBucket? {
        guard let cached = cachedArchiveStats(from: from, to: to, includeYearlyHeatmap: false),
              let summary = cached.summary else { return nil }
        return Self.widgetStatsBucket(from: summary)
    }

    private static func widgetStatsBucket(from summary: BookDockServer.ReadingSummary) -> WidgetStatsBucket {
        let scope = summary.scope
        return WidgetStatsBucket(
            durationSeconds: scope?.totalSeconds ?? summary.totalSeconds,
            finishedBooks: scope?.finishedBooks,
            readingDays: scope?.totalDays ?? summary.totalDays,
            totalBooks: scope?.totalBooks ?? summary.totalBooks,
            totalWordsRead: scope?.totalWordsRead ?? summary.totalWordsRead,
            longestStreak: scope?.longestStreak ?? summary.longestStreak
        )
    }

    private static func currentMonthRange(from base: Date = .now) -> (from: String, to: String) {
        let calendar = Calendar.current
        let comps = calendar.dateComponents([.year, .month], from: base)
        let year = comps.year ?? calendar.component(.year, from: base)
        let month = comps.month ?? calendar.component(.month, from: base)
        let from = String(format: "%04d-%02d-01", year, month)
        let to = dayString(daysOffset: 0, from: base)
        return (from, to)
    }

    private static func hasInstalledWidget(kind: String) async -> Bool {
        await withCheckedContinuation { continuation in
            WidgetCenter.shared.getCurrentConfigurations { result in
                switch result {
                case .success(let infos):
                    continuation.resume(returning: infos.contains { $0.kind == kind })
                case .failure:
                    continuation.resume(returning: false)
                }
            }
        }
    }

    private func buildWidgetBookSnapshot(
        for item: LibraryBookItem?,
        server: BookDockServer?,
        account: ServerAccount?
    ) async -> WidgetBookSnapshot? {
        guard let item else { return nil }
        switch item {
        case .device(let book, _):
            let bookID = book.id
            let fileName = "device-\(bookID.uuidString).jpg"
            let (savedFile, ambient) = await Task.detached(priority: .utility) { () -> (String?, WidgetColorRGBA?) in
                guard let raw = try? DeviceLibrary.coverData(bookID, archive: false),
                      let thumb = DiskImageCache.decodeThumbnail(data: raw, maxPixelSize: 220) else {
                    return (nil, nil)
                }
                return Self.persistWidgetCover(thumb, fileName: fileName)
            }.value
            return WidgetBookSnapshot(
                source: "device",
                bookID: bookID.uuidString,
                title: book.title,
                author: book.displayAuthor,
                progress: item.progress,
                coverFileName: savedFile,
                ambientColor: ambient
            )

        case .server(let book, _):
            var savedFile: String?
            var ambient: WidgetColorRGBA?
            if let server, let account, let coverKey = book.coverKey {
                let keyParts = [account.instance.absoluteString, account.id, book.id]
                let version = book.coverVersion ?? Data(SHA256.hash(data: Data(coverKey.utf8))).base64EncodedString()
                    .replacingOccurrences(of: "+", with: "-")
                    .replacingOccurrences(of: "/", with: "_")
                    .replacingOccurrences(of: "=", with: "")
                let cacheKey = "cover:" + ReadingContent.hash(keyParts + [version])
                let legacyKey = book.coverVersion == nil ? "cover:" + ReadingContent.hash(keyParts + [coverKey]) : nil
                let fileName = "server-\(ReadingContent.hash(keyParts + [version])).jpg"
                let loaded = await CoverImageCache.shared.load(
                    cacheKey: cacheKey,
                    fallbackKey: legacyKey,
                    bookID: book.id,
                    server: server,
                    account: account,
                    archive: false,
                    tier: .medium,
                    maxPixelSize: 220
                )
                if case .image(let image) = loaded {
                    let result = await Task.detached(priority: .utility) {
                        Self.persistWidgetCover(image, fileName: fileName)
                    }.value
                    savedFile = result.0
                    ambient = result.1
                }
            }
            return WidgetBookSnapshot(
                source: "server",
                bookID: book.id,
                title: book.title,
                author: book.author,
                progress: item.progress,
                coverFileName: savedFile,
                ambientColor: ambient
            )
        }
    }

    private nonisolated static func persistWidgetCover(_ image: UIImage, fileName: String) -> (String?, WidgetColorRGBA?) {
        let dominant = CoverDominantColorExtractor.dominantColor(in: image)
        let ambient: WidgetColorRGBA? = dominant.flatMap { color in
            var r: CGFloat = 0
            var g: CGFloat = 0
            var b: CGFloat = 0
            var a: CGFloat = 0
            guard color.getRed(&r, green: &g, blue: &b, alpha: &a) else { return nil }
            return WidgetColorRGBA(r: Double(r), g: Double(g), b: Double(b), a: Double(a))
        }
        guard let coversDir = BookDockWidgetStore.coversDirectory,
              let destination = BookDockWidgetStore.coverURL(for: fileName),
              let jpeg = image.jpegData(compressionQuality: 0.78) else {
            return (nil, ambient)
        }
        do {
            try FileManager.default.createDirectory(at: coversDir, withIntermediateDirectories: true)
            try jpeg.write(to: destination, options: .atomic)
            return (fileName, ambient)
        } catch {
            return (nil, ambient)
        }
    }

    // MARK: - Deep Link Routing

    @discardableResult
    func handleWidgetDeepLink(_ url: URL) -> Bool {
        guard let link = BookDockDeepLink.parse(url) else { return false }
        switch link {
        case .archive, .archiveGoals, .archiveStats:
            pendingWidgetDeepLink = link
            return true
        case .book(let source, let id):
            openBookFromDeepLink(source: source, id: id)
            return true
        case .readerStopTimer:
            NotificationCenter.default.post(name: ReadingLiveActivityNotification.stopTimer, object: nil)
            return true
        }
    }

    private func isBookCurrentlyOpen(source: String, id: String) -> Bool {
        if let content = publication?.content {
            switch content {
            case .device(let bookID, _):
                if source == "device" && bookID.uuidString.caseInsensitiveCompare(id) == .orderedSame {
                    return true
                }
            case .server(_, _, let bookVersionID, _):
                if source == "server" && bookVersionID == id {
                    return true
                }
            }
        }
        if source == "server", openingBook?.id == id {
            return true
        }
        return false
    }

    private func openBookFromDeepLink(source: String, id: String) {
        if isBookCurrentlyOpen(source: source, id: id) {
            return
        }
        if source == "device" {
            guard let uuid = UUID(uuidString: id) else {
                showToast(.warning, bookDockText("未找到该书籍。"))
                return
            }
            if let existing = deviceBooks.first(where: { $0.id == uuid }) {
                if !showsHiddenBooks, !deviceTaxonomy.visibleIDs.contains(uuid.uuidString) {
                    showToast(.info, bookDockText("该书籍已隐藏。"))
                    return
                }
                openBook(.device(existing, readStatus: deviceReadStatuses[uuid] ?? .idle), archiveMark: nil)
                return
            }
            if let fresh = try? DeviceLibrary.book(uuid), fresh.deletedAt == nil, fresh.catalogRemoved != true {
                openBook(.device(fresh, readStatus: deviceReadStatuses[uuid] ?? .idle), archiveMark: nil)
                return
            }
            showToast(.warning, bookDockText("未找到该书籍，可能已移除。"))
            return
        }

        if source == "server" {
            guard server != nil else {
                showToast(.info, bookDockText("请先连接服务器以打开该书籍。"))
                return
            }
            let downloadedIDs = Set(downloadedBooks.map(\.id))
            let candidates = serverRecentBooks + serverBooks + downloadedBooks + cachedServerBooks.map(\.book)
            if let matched = candidates.first(where: { $0.id == id && $0.deletedAt == nil }) {
                if !showsHiddenBooks, matched.effectiveHidden == true {
                    showToast(.info, bookDockText("该书籍已隐藏。"))
                    return
                }
                let item = LibraryBookItem.server(applyingCatalogProgress(to: matched), downloaded: downloadedIDs.contains(matched.id))
                openBook(item, archiveMark: nil)
                return
            }
            showToast(.warning, bookDockText("未找到该书籍，可能已移除或已切换账号。"))
        }
    }
}
