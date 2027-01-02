import SwiftUI

struct ReaderDataSheet: View {
    let records: ReaderDeviceRecords
    let revisionID: String
    let fraction: Double?
    let busy: Bool
    var content: ReadingContent? = nil
    var initialOverview: BookDockServer.ReadingBookOverview? = nil
    var initialLedger: BookDockServer.ReadingBookOverview.Ledger? = nil
    var server: BookDockServer? = nil
    var onOverviewUpdated: ((BookDockServer.ReadingBookOverview) -> Void)? = nil
    var onDataMutated: (() async -> Void)? = nil

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dismiss) private var dismiss
    @State private var deviceWordCount: Int?
    @State private var overview: BookDockServer.ReadingBookOverview?
    @State private var ledger: BookDockServer.ReadingBookOverview.Ledger?
    @State private var loadedSessions: [ReaderTime]
    @State private var nextSessionCursor: String?
    @State private var loadingInitial = false
    @State private var loadingMoreSessions = false
    @State private var loadMoreError: String?
    @State private var showAddTimeSheet = false
    @State private var editingSession: ReaderTime?
    @State private var deletingSession: ReaderTime?
    @State private var editingCompletion: ArchiveCompletionItem?
    @State private var deletingCompletion: ArchiveCompletionItem?
    @State private var mutating = false
    @State private var mutationError: String?

    init(
        records: ReaderDeviceRecords,
        revisionID: String,
        fraction: Double?,
        busy: Bool,
        content: ReadingContent? = nil,
        initialOverview: BookDockServer.ReadingBookOverview? = nil,
        initialLedger: BookDockServer.ReadingBookOverview.Ledger? = nil,
        server: BookDockServer? = nil,
        onOverviewUpdated: ((BookDockServer.ReadingBookOverview) -> Void)? = nil,
        onDataMutated: (() async -> Void)? = nil
    ) {
        self.records = records
        self.revisionID = revisionID
        self.fraction = fraction
        self.busy = busy
        self.content = content
        self.initialOverview = initialOverview
        self.initialLedger = initialLedger
        self.server = server
        self.onOverviewUpdated = onOverviewUpdated
        self.onDataMutated = onDataMutated
        let cachedOverview: BookDockServer.ReadingBookOverview?
        if let initialOverview {
            cachedOverview = initialOverview
        } else if let content, let server, let scope = try? server.readingScope(content) {
            cachedOverview = server.cachedReadingBookOverview(bookID: scope.book)
        } else {
            cachedOverview = nil
        }
        _overview = State(initialValue: cachedOverview)
        _ledger = State(initialValue: cachedOverview?.ledger ?? initialLedger)
        _loadedSessions = State(initialValue: cachedOverview?.sessions.items ?? records.sessions)
        _nextSessionCursor = State(initialValue: cachedOverview?.sessions.nextCursor)
    }

    private var isRemote: Bool {
        if case .server = content { return true }
        return false
    }

    private var effectiveLedger: BookDockServer.ReadingBookOverview.Ledger? {
        overview?.ledger ?? ledger
    }

    private var effectiveSessions: [ReaderTime] {
        isRemote && overview != nil ? loadedSessions : records.sessions
    }

    private var effectiveDaily: [BookDockServer.ReadingDailyItem] {
        if let statsDaily = overview?.stats.daily {
            return statsDaily
        }
        let totals = ReaderTime.dailyTotals(effectiveSessions)
        return totals.keys.sorted().map { date in
            BookDockServer.ReadingDailyItem(date: date, durationSeconds: totals[date] ?? 0)
        }
    }

    private var effectiveCompletions: [ArchiveCompletionItem] {
        if let remote = effectiveLedger?.completions {
            return remote
                .sorted { $0.completedAt < $1.completedAt }
                .map { ArchiveCompletionItem(id: $0.id, completedAt: $0.completedAt, createdAt: $0.createdAt) }
        }
        return (records.completions ?? [])
            .sorted { $0.completedAt < $1.completedAt }
            .map { ArchiveCompletionItem(id: $0.id, completedAt: $0.completedAt, createdAt: $0.createdAt) }
    }

    private var effectiveTotalSeconds: Int {
        overview?.stats.totalSeconds
            ?? effectiveLedger?.totalSeconds
            ?? effectiveSessions.reduce(0) { $0 + $1.durationSeconds }
    }

    private var effectiveReadingDays: Int {
        if let days = overview?.stats.readingDays ?? effectiveLedger?.readingDays { return days }
        let totals = ReaderTime.dailyTotals(effectiveSessions)
        return totals.values.filter { $0 >= 60 }.count
    }

    private var effectiveCoverageIntervals: [(start: Double, end: Double)] {
        if let intervals = effectiveLedger?.coverageIntervals, !intervals.isEmpty {
            return intervals.compactMap { pair in
                guard pair.count >= 2 else { return nil }
                let s = min(1, max(0, pair[0]))
                let e = min(1, max(0, pair[1]))
                return e > s ? (s, e) : nil
            }
        }
        if let coverage = effectiveLedger?.coverage, coverage > 0 {
            return [(0, min(1, coverage))]
        }
        if let fraction, fraction > 0 {
            return [(0, min(1, fraction))]
        }
        return []
    }

    private var progressPercentText: String {
        let value: Double?
        if let fraction {
            value = fraction * 100
        } else if let coverage = effectiveLedger?.coverage {
            value = coverage * 100
        } else {
            value = nil
        }
        guard let value else { return "—" }
        let clamped = min(100, max(0, value))
        let rounded = Int(clamped.rounded())
        return "\(rounded)%"
    }

    private var statusBadgeLabel: String {
        let effectiveStatus = effectiveLedger?.readStatus.flatMap(ReaderReadStatus.init(rawValue:)) ?? records.status
        let completionCount = effectiveCompletions.count
        if completionCount > 1 {
            return String(format: bookDockText("已读完 %lld 次"), completionCount)
        }
        if effectiveStatus == .finished {
            return bookDockText("已读完")
        }
        return effectiveStatus.label
    }

    private var deviceSessionWords: [Double] {
        effectiveSessions.compactMap {
            DeviceReadingStatistics.knownWords(in: $0, revision: revisionID, wordCount: deviceWordCount)
        }
    }

    private var wordSummary: (count: Int?, partial: Bool) {
        if let stats = overview?.stats {
            return (stats.totalWordsRead, stats.wordState == "partial")
        }
        if let effectiveLedger {
            return (effectiveLedger.totalWordsRead, effectiveLedger.wordState == "partial")
        }
        let words = deviceSessionWords
        guard !words.isEmpty else { return (nil, false) }
        return (Int(words.reduce(0, +).rounded()), words.count < effectiveSessions.count)
    }

    private var estimatedRemainingSeconds: Int? {
        if let serverRemaining = overview?.stats.remainingSeconds, serverRemaining.isFinite, serverRemaining >= 0 {
            return Int(serverRemaining.rounded())
        }
        guard let progress = fraction ?? effectiveLedger?.coverage,
              progress > 0.01,
              effectiveTotalSeconds > 0 else { return nil }
        let clamped = min(1.0, progress)
        return max(0, Int((Double(effectiveTotalSeconds) * (1.0 - clamped) / clamped).rounded()))
    }

    private var canMutate: Bool {
        content != nil && (!isRemote || server != nil)
    }

    var body: some View {
        let background = readerPanelBackground(for: colorScheme)
        NavigationStack {
            let isWaitingForFirstRemoteOverview = isRemote && overview == nil && effectiveLedger == nil && loadingInitial
            let isEmpty = !isWaitingForFirstRemoteOverview && effectiveTotalSeconds == 0 && effectiveSessions.isEmpty && effectiveCompletions.isEmpty && effectiveReadingDays == 0

            Group {
                if isWaitingForFirstRemoteOverview {
                    DelayedLoadingView(active: true) {
                        ScrollView {
                            VStack(alignment: .leading, spacing: 18) {
                                overviewHeaderCard
                                VStack(spacing: 10) {
                                    ForEach(0..<3, id: \.self) { _ in
                                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                                            .fill(Color(.secondarySystemGroupedBackground))
                                            .frame(height: 44)
                                    }
                                }
                            }
                            .padding(.horizontal, 16)
                            .padding(.top, 12)
                            .skeletonPlaceholder()
                        }
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else if isEmpty {
                    ContentUnavailableView {
                        Label(bookDockText("还没有阅读数据"), systemImage: "chart.bar")
                    } description: {
                        Text(bookDockText("开始阅读后，这里会记录你的阅读时长与进度"))
                    } actions: {
                        if canMutate {
                            Button(bookDockText("补录阅读时长")) {
                                showAddTimeSheet = true
                            }
                            .buttonStyle(.bordered)
                        }
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    ScrollView {
                        VStack(alignment: .leading, spacing: 18) {
                            overviewHeaderCard

                            BookReadingTimelineView(
                                sessions: effectiveSessions,
                                daily: effectiveDaily,
                                completions: effectiveCompletions,
                                canAddTime: canMutate,
                                canMutateSessions: canMutate,
                                canMutateCompletions: canMutate,
                                hasMoreSessions: isRemote && nextSessionCursor != nil,
                                loadMoreError: loadMoreError,
                                onAddTime: { showAddTimeSheet = true },
                                onEditSession: { editingSession = $0 },
                                onDeleteSession: { deletingSession = $0 },
                                onEditCompletion: { editingCompletion = $0 },
                                onDeleteCompletion: { deletingCompletion = $0 },
                                onLoadMore: { Task { await loadMoreSessions() } }
                            )
                        }
                        .padding(.horizontal, 16)
                        .padding(.top, 12)
                        .padding(.bottom, 24)
                    }
                }
            }
            .background(background)
            .disabled(busy || mutating)
            .navigationTitle(bookDockText("阅读数据"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        dismiss()
                    } label: {
                        Label(bookDockText("关闭"), systemImage: "xmark")
                    }
                    .tint(.primary)
                }
            }
            .task {
                async let overview: Void = loadOverview()
                if let content {
                    _ = await ArchiveChapterProgressCache.load(for: content, server: server)
                }
                await overview
            }
            .sheet(isPresented: $showAddTimeSheet) {
                if let content {
                    ArchiveTimeFormSheet(
                        server: server,
                        content: content,
                        editing: nil,
                        initialStartFraction: effectiveLedger?.coverage ?? fraction
                    ) {
                        await reloadAfterMutation()
                    }
                }
            }
            .sheet(item: $editingSession) { session in
                if let content {
                    ArchiveTimeFormSheet(server: server, content: content, editing: session) {
                        await reloadAfterMutation()
                    }
                }
            }
            .sheet(item: $editingCompletion) { completion in
                if let content {
                    BookCompletionEditSheet(completion: completion, content: content, server: server) {
                        await reloadAfterMutation()
                    }
                }
            }
            .alert(
                bookDockText("删除这条阅读记录？"),
                isPresented: Binding(
                    get: { deletingSession != nil },
                    set: { if !$0 { deletingSession = nil } }
                )
            ) {
                Button(bookDockText("删除"), role: .destructive) {
                    if let session = deletingSession {
                        deletingSession = nil
                        Task { await performDeleteSession(session) }
                    }
                }
                Button(bookDockText("取消"), role: .cancel) {
                    deletingSession = nil
                }
            }
            .alert(
                bookDockText("删除这条读完记录？"),
                isPresented: Binding(
                    get: { deletingCompletion != nil },
                    set: { if !$0 { deletingCompletion = nil } }
                )
            ) {
                Button(bookDockText("删除"), role: .destructive) {
                    if let completion = deletingCompletion {
                        deletingCompletion = nil
                        Task { await performDeleteCompletion(completion) }
                    }
                }
                Button(bookDockText("取消"), role: .cancel) {
                    deletingCompletion = nil
                }
            }
            .alert(
                bookDockText("操作失败"),
                isPresented: Binding(
                    get: { mutationError != nil },
                    set: { if !$0 { mutationError = nil } }
                )
            ) {
                Button(bookDockText("好"), role: .cancel) {}
            } message: {
                if let mutationError {
                    Text(mutationError)
                }
            }
        }
        .presentationBackground(background)
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
    }

    private var overviewHeaderCard: some View {
        let words = wordSummary
        return VStack(spacing: 14) {
            HStack(spacing: 16) {
                VStack(spacing: 8) {
                    ReaderCoverageRingView(
                        intervals: effectiveCoverageIntervals,
                        centerText: progressPercentText
                    )
                    .frame(width: 84, height: 84)

                    Text(statusBadgeLabel)
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(Color(.secondarySystemFill), in: Capsule())
                }

                Grid(alignment: .leading, horizontalSpacing: 14, verticalSpacing: 12) {
                    GridRow {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(bookDockText("总时长"))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            ArchiveDurationHeroText(seconds: effectiveTotalSeconds, numberSize: 19, unitSize: 11)
                                .lineLimit(1)
                                .minimumScaleFactor(0.75)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)

                        VStack(alignment: .leading, spacing: 2) {
                            Text(bookDockText("预计剩余"))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            if let remaining = estimatedRemainingSeconds {
                                ArchiveDurationHeroText(seconds: remaining, numberSize: 19, unitSize: 11)
                                    .lineLimit(1)
                                    .minimumScaleFactor(0.75)
                            } else {
                                Text("—")
                                    .font(.system(size: 19, weight: .bold, design: .rounded))
                                    .foregroundStyle(.secondary)
                            }
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }

                    GridRow {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(bookDockText("阅读天数"))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            ArchiveMetricNumberUnit(
                                number: "\(effectiveReadingDays)",
                                unit: bookDockText("天"),
                                numberSize: 19,
                                unitSize: 11
                            )
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)

                        VStack(alignment: .leading, spacing: 2) {
                            Text(bookDockText("已读字数"))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            if let count = words.count, count > 0 {
                                ArchiveWordMetricHero(words: count, numberSize: 19, unitSize: 11)
                                    .lineLimit(1)
                                    .minimumScaleFactor(0.75)
                            } else {
                                Text("—")
                                    .font(.system(size: 19, weight: .bold, design: .rounded))
                                    .foregroundStyle(.secondary)
                            }
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                }
            }
        }
        .padding(16)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private func loadOverview(force: Bool = false) async {
        if case let .device(bookID, revID) = content {
            guard let book = try? DeviceLibrary.book(bookID), book.content.revisionID == revID else { return }
            let cached = await DeviceReadingStatistics.cacheEpubWordCount(book)
            if !Task.isCancelled { deviceWordCount = cached }
            return
        }
        guard let content, let server, let scope = try? server.readingScope(content) else { return }
        if overview == nil, let cached = server.cachedReadingBookOverview(bookID: scope.book) {
            overview = cached
            ledger = cached.ledger
            loadedSessions = cached.sessions.items
            nextSessionCursor = cached.sessions.nextCursor
        }
        if overview == nil { loadingInitial = true }
        defer { loadingInitial = false }
        if let fetched = try? await server.readingBookOverview(bookID: scope.book, force: force), !Task.isCancelled {
            overview = fetched
            ledger = fetched.ledger
            loadedSessions = fetched.sessions.items
            nextSessionCursor = fetched.sessions.nextCursor
            loadMoreError = nil
            onOverviewUpdated?(fetched)
        } else if ledger == nil, let fetchedLedger = try? await server.readingCompletionLedger(for: content), !Task.isCancelled {
            ledger = fetchedLedger
        }
    }

    private func reloadAfterMutation() async {
        await loadOverview(force: true)
        await onDataMutated?()
    }

    private func loadMoreSessions() async {
        guard !loadingMoreSessions, let cursor = nextSessionCursor, let content, let server else { return }
        loadingMoreSessions = true
        loadMoreError = nil
        defer { loadingMoreSessions = false }
        do {
            let page = try await server.archiveSessions(for: content, cursor: cursor)
            let existingIDs = Set(loadedSessions.map(\.id))
            loadedSessions.append(contentsOf: page.items.filter { !existingIDs.contains($0.id) })
            nextSessionCursor = page.nextCursor
        } catch {
            loadMoreError = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func performDeleteSession(_ session: ReaderTime) async {
        guard let content, !mutating else { return }
        mutating = true
        defer { mutating = false }
        do {
            try await ArchiveCommands.deleteTime(session.id, content: content, server: server)
            await reloadAfterMutation()
        } catch {
            mutationError = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func performDeleteCompletion(_ completion: ArchiveCompletionItem) async {
        guard let content, !mutating else { return }
        mutating = true
        defer { mutating = false }
        do {
            try await ArchiveCommands.deleteCompletion(id: completion.id, content: content, server: server)
            await reloadAfterMutation()
        } catch {
            mutationError = BookDockServer.userFacingMessage(for: error)
        }
    }
}

private struct ReaderCoverageRingView: View {
    let intervals: [(start: Double, end: Double)]
    let centerText: String

    var body: some View {
        ZStack {
            Circle()
                .stroke(Color.primary.opacity(0.08), lineWidth: 8)

            ForEach(Array(intervals.enumerated()), id: \.offset) { _, segment in
                Circle()
                    .trim(from: segment.start, to: segment.end)
                    .stroke(Color.green, style: StrokeStyle(lineWidth: 8, lineCap: .round))
                    .rotationEffect(.degrees(-90))
            }

            Text(centerText)
                .font(.subheadline.bold().monospacedDigit())
                .foregroundStyle(.primary)
                .lineLimit(1)
                .minimumScaleFactor(0.75)
        }
    }
}

#if DEBUG
#Preview("阅读器 · 数据") {
    let nowMs = Int(Date().timeIntervalSince1970 * 1000)
    Color(red: 0.98, green: 0.96, blue: 0.90)
        .ignoresSafeArea()
        .sheet(isPresented: .constant(true)) {
            ReaderDataSheet(
                records: ReaderDeviceRecords(
                    marks: [],
                    sessions: [
                        ReaderTime(id: "t1", startedAt: nowMs - 5_400_000, endedAt: nowMs - 2_700_000, durationSeconds: 2700, date: "2026-11-28", timezone: "Asia/Shanghai", source: "auto", startFraction: 0.34, endFraction: 0.42),
                        ReaderTime(id: "t2", startedAt: nowMs - 90_000_000, endedAt: nowMs - 88_200_000, durationSeconds: 1800, date: "2026-11-26", timezone: "Asia/Shanghai", source: "manual", startFraction: 0.20, endFraction: 0.28),
                    ],
                    status: .reading
                ),
                revisionID: "rev-1",
                fraction: 0.42,
                busy: false,
                initialLedger: BookDockServer.ReadingBookOverview.Ledger(
                    sourceAvailable: true,
                    completions: [],
                    readStatus: "reading",
                    coverage: 0.42,
                    coverageIntervals: [[0.0, 0.28], [0.34, 0.42]],
                    totalSeconds: 4500,
                    readingDays: 2,
                    totalWordsRead: 32500,
                    earliestDate: "2026-11-26"
                )
            )
        }
}
#endif
