import CoreImage
import CoreImage.CIFilterBuiltins
import SwiftUI
import UIKit
import UniformTypeIdentifiers

enum ArchiveTheme {
    /// Editorial sage-teal primary accent for reading duration trends & heatmaps.
    static let chartAccent = Color(UIColor { traits in
        traits.userInterfaceStyle == .dark
            ? UIColor(red: 0.38, green: 0.70, blue: 0.61, alpha: 1)
            : UIColor(red: 0.19, green: 0.48, blue: 0.41, alpha: 1)
    })

    /// Warm amber accent for reading days & streaks.
    static let amberAccent = Color(UIColor { traits in
        traits.userInterfaceStyle == .dark
            ? UIColor(red: 0.89, green: 0.67, blue: 0.36, alpha: 1)
            : UIColor(red: 0.76, green: 0.49, blue: 0.16, alpha: 1)
    })

    /// Calm slate-indigo accent for books & hourly reading rhythm.
    static let indigoAccent = Color(UIColor { traits in
        traits.userInterfaceStyle == .dark
            ? UIColor(red: 0.52, green: 0.63, blue: 0.88, alpha: 1)
            : UIColor(red: 0.31, green: 0.42, blue: 0.66, alpha: 1)
    })

    /// Muted plum accent for word count & taxonomy breakdown.
    static let plumAccent = Color(UIColor { traits in
        traits.userInterfaceStyle == .dark
            ? UIColor(red: 0.73, green: 0.56, blue: 0.82, alpha: 1)
            : UIColor(red: 0.52, green: 0.36, blue: 0.61, alpha: 1)
    })
}

struct ArchiveView: View {
    @Bindable var model: AppModel
    var isPreview = false

    @State private var showModuleSettings = false
    @State private var showGoalSettings = false
    @State private var showExportSheet = false
    @State private var showImportSheet = false
    @State private var refreshingFromTab = false
    @State private var detailBook: LibraryBookItem?
    @State private var createShelfForBook: LibraryBookItem?
    @State private var newShelfName = ""
    @State private var confirmingDeleteBook: LibraryBookItem?
    @Environment(\.undoManager) private var undoManager

    private var visibleModules: [ArchiveModule] {
        model.appPreferences.visibleArchiveModules
    }

    var body: some View {
        NavigationStack {
            withBookActions(archiveScrollContent)
        }
    }

    private var coldFailure: String? {
        guard !model.archiveHasSnapshot, model.archiveBooks.isEmpty,
              (model.readingSummary?.totalSeconds ?? 0) == 0 else { return nil }
        return model.archiveLoadError
    }

    private var archiveScrollContent: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                if let coldFailure {
                    VStack(spacing: 10) {
                        Text(coldFailure)
                            .foregroundStyle(.secondary)
                            .font(.subheadline)
                            .multilineTextAlignment(.center)
                        Button(bookDockText("重试")) {
                            Task { await model.refreshArchive() }
                        }
                        .buttonStyle(.bordered)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 24)
                }
                ForEach(visibleModules.filter { coldFailure == nil || $0 == .readingNow }) { module in
                    switch module {
                    case .goals:
                        ArchiveGoalsCard(
                            snapshot: model.readingGoalSnapshot,
                            isLoading: (isInitialArchiveLoading && model.readingSummary == nil)
                                || (model.isReadingGoalsPending && !model.archiveOfflineFallback && model.archiveLoadError == nil),
                            onTapSettings: { showGoalSettings = true }
                        )
                    case .readingNow:
                        if !model.recentBooks.isEmpty {
                            readingNowSection
                        }
                    case .summary:
                        summarySection
                    case .books:
                        booksSection
                    }
                }
            }
            .padding(.horizontal, 20)
            .padding(.top, 8)
            .padding(.bottom, 32)
            .frame(maxWidth: 820, alignment: .leading)
            .frame(maxWidth: .infinity)
            .rootScrollAnchor()
        }
        .modifier(RootScrollTrackingModifier(refresh: requestTabRefresh))
        .modifier(TabRefreshModifier(isRefreshing: $refreshingFromTab) {
            await model.refreshArchive(userInitiated: true)
        })
        .background(Color(.systemGroupedBackground))
        .navigationTitle(bookDockText("档案"))
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Menu {
                    Button {
                        showModuleSettings = true
                    } label: {
                        Label(bookDockText("自定义模块"), systemImage: "slider.horizontal.3")
                    }

                    Divider()

                    Button {
                        showImportSheet = true
                    } label: {
                        Label(bookDockText("导入阅读档案"), systemImage: "square.and.arrow.down")
                    }

                    Button {
                        showExportSheet = true
                    } label: {
                        Label(bookDockText("导出阅读档案"), systemImage: "square.and.arrow.up")
                    }
                } label: {
                    Image(systemName: "ellipsis.circle")
                }
                .accessibilityLabel(bookDockText("更多操作"))
            }
        }
        .tint(.primary)
        .refreshable {
            guard !isPreview else { return }
            await model.refreshArchive(userInitiated: true)
        }
        .sheet(isPresented: $showModuleSettings) {
            ArchiveModuleSettingsSheet(model: model)
        }
        .sheet(isPresented: $showGoalSettings) {
            ReadingGoalsSettingsSheet(model: model)
        }
        .sheet(isPresented: $showExportSheet) {
            ArchiveDataExportSheet(model: model, bookEntry: nil)
        }
        .sheet(isPresented: $showImportSheet) {
            ArchiveImportSheet(model: model)
        }
        .onAppear {
            consumeWidgetDeepLink()
        }
        .onChange(of: model.pendingWidgetDeepLink) { _, _ in
            consumeWidgetDeepLink()
        }
    }

    private func requestTabRefresh() {
        guard !isPreview, !model.archiveRefreshing, !refreshingFromTab else { return }
        refreshingFromTab = true
    }

    private func consumeWidgetDeepLink() {
        guard let link = model.pendingWidgetDeepLink else { return }
        switch link {
        case .archiveGoals:
            model.pendingWidgetDeepLink = nil
            showGoalSettings = true
        case .archiveStats, .archive:
            model.pendingWidgetDeepLink = nil
        case .book, .readerStopTimer:
            break
        }
    }

    private func withBookActions<Content: View>(_ content: Content) -> some View {
        let deleteBook = confirmingDeleteBook
        let deletesCollectedBook = deleteBook?.serverBook?.kind == "shared"
        return content
            .navigationDestination(item: $detailBook) { book in
                BookDetailView(model: model, initialBook: book)
            }
            .alert(
                bookDockText("新建书架"),
                isPresented: Binding(get: { createShelfForBook != nil }, set: { if !$0 { createShelfForBook = nil } }),
                presenting: createShelfForBook
            ) { book in
                TextField(bookDockText("书架名称"), text: $newShelfName)
                Button(bookDockText("创建")) {
                    let name = newShelfName.trimmingCharacters(in: .whitespacesAndNewlines)
                    guard !name.isEmpty else { return }
                    Task {
                        do {
                            let created = try await model.createShelf(name: name, forceDevice: !model.isConnected)
                            try await model.updateBookOrganization(for: book, shelfID: .set(created.id))
                        } catch {
                            model.showError(error)
                        }
                    }
                }
                Button(bookDockText("取消"), role: .cancel) {}
            }
            .removeBooksConfirmationDialog(
                title: deletesCollectedBook
                    ? bookDockText("彻底删除《\(deleteBook?.title ?? "")》？")
                    : bookDockText("将《\(deleteBook?.title ?? "")》移至回收站？"),
                isPresented: Binding(
                    get: { confirmingDeleteBook != nil },
                    set: { if !$0 { confirmingDeleteBook = nil } }
                ),
                includesPermanentDeletion: deletesCollectedBook
            ) { deleteReadingData in
                guard let book = deleteBook else { return }
                let connection = model.server
                let account = connection?.account
                confirmingDeleteBook = nil
                Task {
                    guard model.server === connection, connection?.account == account else { return }
                    do {
                        try await model.moveToTrash(book, deleteReadingData: deleteReadingData, undoManager: undoManager)
                        await model.refreshArchive()
                    } catch {
                        model.showError(error)
                    }
                }
            }
    }

    private var readingNowSection: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(bookDockText("正在读"))
                .font(.title3.bold())
                .foregroundStyle(.primary)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 12) {
                    ForEach(model.recentBooks) { book in
                        Button {
                            model.openBook(book)
                        } label: {
                            ArchiveReadingNowCard(book: book, server: model.server)
                        }
                        .buttonStyle(.plain)
                        .contentShape(.contextMenuPreview, RoundedRectangle(cornerRadius: 14, style: .continuous))
                        .contextMenu {
                            BookContextMenuContent(
                                book: book,
                                model: model,
                                inTrash: false,
                                onShowDetail: { detailBook = $0 },
                                onMoveToShelf: {
                                    newShelfName = ""
                                    createShelfForBook = $0
                                },
                                onDelete: { confirmingDeleteBook = $0 }
                            )
                        }
                    }
                }
                .padding(.vertical, 6)
            }
            .padding(.horizontal, -20)
            .contentMargins(.horizontal, 20, for: .scrollContent)
        }
    }

    private var isInitialArchiveLoading: Bool {
        !isPreview && model.isConnected && !model.archiveHasSnapshot && model.archiveLoadError == nil && !model.archiveOfflineFallback
    }

    private var summarySection: some View {
        let weekSeconds: Int = {
            if let summaryWeek = model.readingSummary?.weekSeconds { return summaryWeek }
            return model.recentDailyReading.reduce(0) { $0 + $1.durationSeconds }
        }()
        let prevWeekSeconds = model.readingSummary?.prevWeekSeconds ?? 0
        let todaySeconds = model.readingSummary?.todaySeconds ?? 0
        let totalSeconds = model.readingSummary?.totalSeconds ?? 0
        let totalWords = model.readingSummary?.totalWordsRead ?? 0
        let notesCount = model.archiveTotals.highlights + model.archiveTotals.ideas

        let subtitleText: String = {
            if todaySeconds > 0 {
                if prevWeekSeconds > 0 && weekSeconds > prevWeekSeconds {
                    let delta = weekSeconds - prevWeekSeconds
                    return bookDockText("今日 \(formatArchiveDuration(todaySeconds)) · 较上周 +\(formatArchiveDuration(delta))")
                }
                return bookDockText("今日 \(formatArchiveDuration(todaySeconds))")
            }
            if prevWeekSeconds > 0 && weekSeconds != prevWeekSeconds {
                let delta = abs(weekSeconds - prevWeekSeconds)
                let sign = weekSeconds > prevWeekSeconds ? "+" : "-"
                return bookDockText("较上周 \(sign)\(formatArchiveDuration(delta))")
            }
            if weekSeconds > 0 {
                return bookDockText("今日尚未开始阅读")
            }
            return bookDockText("本周尚未开始阅读")
        }()

        let footerTrailing: String = {
            var parts: [String] = []
            if totalWords >= 10_000 {
                parts.append(wordCountMetric(totalWords).text)
            }
            if notesCount > 0 {
                parts.append(bookDockText("\(notesCount) 条笔记"))
            }
            return parts.joined(separator: " · ")
        }()

        return VStack(alignment: .leading, spacing: 12) {
            NavigationLink {
                ArchiveStatsDetailView(model: model, isPreview: isPreview)
            } label: {
                HStack(alignment: .center, spacing: 4) {
                    Text(bookDockText("阅读统计"))
                        .font(.title3.bold())
                        .foregroundStyle(.primary)
                    Image(systemName: "chevron.right")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(.tertiary)
                }
            }
            .buttonStyle(.plain)

            NavigationLink {
                ArchiveStatsDetailView(model: model, isPreview: isPreview)
            } label: {
                VStack(alignment: .leading, spacing: 14) {
                    HStack(alignment: .bottom, spacing: 14) {
                        VStack(alignment: .leading, spacing: 6) {
                            Text(bookDockText("本周阅读"))
                                .font(.caption.weight(.medium))
                                .foregroundStyle(.secondary)

                            ArchiveDurationHeroText(seconds: weekSeconds, numberSize: 30, unitSize: 14)
                                .lineLimit(1)
                                .minimumScaleFactor(0.75)
                                .contentTransition(.numericText())

                            Text(subtitleText)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                                .contentTransition(.numericText())
                        }

                        Spacer(minLength: 4)

                        weeklyMiniBarChart
                    }

                    if totalSeconds > 0 || !footerTrailing.isEmpty {
                        Divider()

                        HStack(spacing: 8) {
                            if totalSeconds > 0 {
                                Text(bookDockText("累计 \(formatArchiveDuration(totalSeconds))"))
                                    .font(.caption.monospacedDigit())
                                    .foregroundStyle(.secondary)
                            }
                            Spacer(minLength: 8)
                            if !footerTrailing.isEmpty {
                                Text(footerTrailing)
                                    .font(.caption.monospacedDigit())
                                    .foregroundStyle(.tertiary)
                            }
                        }
                    }
                }
                .padding(16)
                .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                .contentShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                .skeletonPlaceholder(active: isInitialArchiveLoading && weekSeconds == 0 && totalSeconds == 0)
            }
            .buttonStyle(.plain)
        }
    }

    private var weeklyMiniBarChart: some View {
        let weekStart = AppModel.currentWeekRange().start
        let todayStr = AppModel.dayString(daysOffset: 0)
        let dailyMap = Dictionary(uniqueKeysWithValues: model.recentDailyReading.map { ($0.date, $0.durationSeconds) })
        let dailyTarget = model.readingGoals.dailySeconds
        let barHeight: CGFloat = 46
        let barWidth: CGFloat = 7
        let columnWidth: CGFloat = 14
        let labels = [
            bookDockText("一"), bookDockText("二"), bookDockText("三"),
            bookDockText("四"), bookDockText("五"), bookDockText("六"), bookDockText("日")
        ]
        let days = (0..<7).map { offset -> (date: String, label: String, seconds: Int, isToday: Bool) in
            let date = AppModel.dayString(daysOffset: offset, from: weekStart)
            return (date, labels[offset], dailyMap[date] ?? 0, date == todayStr)
        }
        let maxSeconds = max(1, max(days.map(\.seconds).max() ?? 1, dailyTarget ?? 0))

        return VStack(spacing: 5) {
            HStack(alignment: .bottom, spacing: 4) {
                ForEach(days, id: \.date) { day in
                    let ratio = CGFloat(day.seconds) / CGFloat(maxSeconds)
                    let metTarget = dailyTarget.map { day.seconds >= $0 }
                    let fillColor: Color = {
                        guard day.seconds > 0 else { return Color(.tertiarySystemFill) }
                        if let metTarget {
                            return metTarget ? ArchiveTheme.chartAccent : ArchiveTheme.chartAccent.opacity(0.30)
                        }
                        return day.isToday ? ArchiveTheme.chartAccent : ArchiveTheme.chartAccent.opacity(0.34)
                    }()

                    RoundedRectangle(cornerRadius: 3.5, style: .continuous)
                        .fill(fillColor)
                        .frame(width: barWidth, height: day.seconds > 0 ? max(8, barHeight * ratio) : 4)
                        .frame(width: columnWidth, height: barHeight, alignment: .bottom)
                }
            }
            .overlay(alignment: .bottom) {
                if let dailyTarget, days.contains(where: { $0.seconds > 0 }) {
                    let targetOffset = barHeight * (CGFloat(dailyTarget) / CGFloat(maxSeconds))
                    GeometryReader { geo in
                        Path { path in
                            let y = max(0.5, geo.size.height - targetOffset)
                            path.move(to: CGPoint(x: 0, y: y))
                            path.addLine(to: CGPoint(x: geo.size.width, y: y))
                        }
                        .stroke(
                            ArchiveTheme.chartAccent.opacity(0.45),
                            style: StrokeStyle(lineWidth: 1, dash: [3, 3])
                        )
                    }
                    .allowsHitTesting(false)
                }
            }

            HStack(spacing: 4) {
                ForEach(days, id: \.date) { day in
                    Text(day.label)
                        .font(.system(size: 10, weight: day.isToday ? .semibold : .regular))
                        .foregroundStyle(day.isToday ? ArchiveTheme.chartAccent : .secondary)
                        .frame(width: columnWidth)
                }
            }
        }
    }

    private var booksSection: some View {
        let allEntries = model.archiveBooks
        let previewEntries = Array(allEntries.prefix(5))

        return VStack(alignment: .leading, spacing: 12) {
            if allEntries.isEmpty {
                Text(bookDockText("书籍档案"))
                    .font(.title3.bold())
                    .foregroundStyle(.primary)
            } else {
                NavigationLink {
                    ArchiveBooksListView(model: model)
                } label: {
                    HStack(alignment: .center, spacing: 4) {
                        Text(bookDockText("书籍档案"))
                            .font(.title3.bold())
                            .foregroundStyle(.primary)
                        Image(systemName: "chevron.right")
                            .font(.subheadline.weight(.bold))
                            .foregroundStyle(.tertiary)
                    }
                }
                .buttonStyle(.plain)
            }

            if previewEntries.isEmpty {
                if isInitialArchiveLoading {
                    DelayedLoadingView(active: true) {
                        archiveBooksPlaceholderCard(count: 3)
                    }
                } else {
                    VStack(spacing: 8) {
                        Text(bookDockText("暂无阅读记录"))
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.secondary)
                        Text(bookDockText("开始阅读或添加笔记后，你的阅读档案会在这里自动积累。"))
                            .font(.caption)
                            .foregroundStyle(.tertiary)
                            .multilineTextAlignment(.center)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 28)
                    .padding(.horizontal, 16)
                    .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
            } else {
                VStack(spacing: 0) {
                    ForEach(Array(previewEntries.enumerated()), id: \.element.id) { index, entry in
                        NavigationLink {
                            BookArchiveView(model: model, entry: entry, allowOpenDetail: true, isPreview: isPreview)
                        } label: {
                            ArchiveBookRowView(entry: entry, server: model.server)
                        }
                        .buttonStyle(.plain)

                        if index < previewEntries.count - 1 {
                            Divider()
                                .padding(.leading, 62)
                        }
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 4)
                .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            }
        }
    }

    private func archiveBooksPlaceholderCard(count: Int) -> some View {
        VStack(spacing: 0) {
            ForEach(0..<count, id: \.self) { index in
                ArchiveBookRowPlaceholder()
                if index < count - 1 {
                    Divider()
                        .padding(.leading, 62)
                }
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 4)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .skeletonPlaceholder()
    }
}

struct ArchiveBookRowPlaceholder: View {
    var body: some View {
        HStack(spacing: 12) {
            SkeletonBlock(width: 40, height: 56, cornerRadius: 6)
            VStack(alignment: .leading, spacing: 6) {
                Text("百年孤独与阅读记录占位标题")
                    .font(.subheadline.weight(.medium))
                    .lineLimit(1)
                Text("12 条笔记 · 3 小时 20 分钟")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            Spacer(minLength: 8)
            Text("3天前")
                .font(.caption2)
                .foregroundStyle(.tertiary)
        }
        .padding(.vertical, 10)
    }
}

private struct ArchiveReadingNowCard: View {
    let book: LibraryBookItem
    let server: BookDockServer?
    @Environment(\.colorScheme) private var colorScheme

    private var progressFraction: Double? {
        book.progressPercent.map { Double($0) / 100 }
    }

    var body: some View {
        HStack(spacing: 12) {
            BookCoverView(book: book, server: server, compact: true)
                .frame(width: 48)
                .shadow(color: .black.opacity(0.14), radius: 5, y: 2)

            VStack(alignment: .leading, spacing: 5) {
                Text(book.title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)

                if let author = book.author, !author.isEmpty {
                    Text(author)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }

                if let fraction = progressFraction {
                    HStack(spacing: 6) {
                        GeometryReader { geo in
                            ZStack(alignment: .leading) {
                                Capsule()
                                    .fill(Color(.tertiarySystemFill))
                                Capsule()
                                    .fill(Color.primary.opacity(0.75))
                                    .frame(width: max(3, geo.size.width * fraction))
                            }
                        }
                        .frame(height: 3)

                        Text("\(Int((fraction * 100).rounded()))%")
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.secondary)
                    }
                    .padding(.top, 2)
                }
            }
        }
        .padding(12)
        .frame(width: 236, alignment: .leading)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .shadow(
            color: .black.opacity(colorScheme == .dark ? 0.22 : 0.06),
            radius: 8,
            y: 3
        )
    }
}

struct ArchiveBookRowView: View {
    let entry: ArchiveBookEntry
    let server: BookDockServer?

    private var summaryLine: String {
        var parts: [String] = []
        if entry.durationSeconds > 0 {
            parts.append(formatArchiveDuration(entry.durationSeconds))
        }
        if entry.highlights > 0 {
            parts.append(bookDockText("\(entry.highlights) 划线"))
        }
        if entry.ideas > 0 {
            parts.append(bookDockText("\(entry.ideas) 想法"))
        }
        if entry.bookmarks > 0 {
            parts.append(bookDockText("\(entry.bookmarks) 书签"))
        }
        if entry.reviews > 0 { parts.append(bookDockText("\(entry.reviews) 书评")) }
        if entry.totalNotes == 0 { parts.append(bookDockText("暂无笔记")) }
        return parts.joined(separator: " · ")
    }

    var body: some View {
        HStack(spacing: 14) {
            BookCoverView(book: entry.previewLibraryItem, server: server, compact: true, archiveCover: true, importedCoverURL: entry.coverURL)
                .frame(width: 48)
                .shadow(color: .black.opacity(0.08), radius: 4, y: 2)

            VStack(alignment: .leading, spacing: 4) {
                Text(entry.title)
                    .font(.body.weight(.medium))
                    .foregroundStyle(.primary)
                    .lineLimit(1)

                if let author = entry.author, !author.isEmpty {
                    Text(author)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }

                Text(summaryLine)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                    .padding(.top, 1)
            }

            Spacer(minLength: 8)

            Image(systemName: "chevron.right")
                .font(.caption.weight(.semibold))
                .foregroundStyle(.tertiary)
        }
        .padding(.vertical, 10)
        .contentShape(Rectangle())
    }
}

struct ArchiveModuleSettingsSheet: View {
    @Bindable var model: AppModel
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                Section {
                    ForEach(model.appPreferences.archiveModuleOrder) { module in
                        Toggle(isOn: Binding(
                            get: { !model.appPreferences.hiddenArchiveModules.contains(module) },
                            set: { visible in
                                if visible {
                                    model.appPreferences.hiddenArchiveModules.remove(module)
                                } else {
                                    model.appPreferences.hiddenArchiveModules.insert(module)
                                }
                            }
                        )) {
                            Label {
                                Text(module.label)
                                    .foregroundStyle(.primary)
                            } icon: {
                                Image(systemName: module.systemImage)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                    .onMove { model.appPreferences.archiveModuleOrder.move(fromOffsets: $0, toOffset: $1) }
                }
                .tint(nil as Color?)
            }
            .listStyle(.insetGrouped)
            .environment(\.editMode, .constant(.active))
            .navigationTitle(bookDockText("自定义模块"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button(bookDockText("完成")) {
                        dismiss()
                    }
                    .fontWeight(.semibold)
                }
            }
        }
    }
}

struct ArchiveDurationHeroText: View {
    let seconds: Int
    var numberSize: CGFloat = 28
    var unitSize: CGFloat = 14
    var numberWeight: Font.Weight = .bold
    var unitWeight: Font.Weight = .medium

    var body: some View {
        let numFont = Font.system(size: numberSize, weight: numberWeight, design: .rounded).monospacedDigit()
        let unitFont = Font.system(size: unitSize, weight: unitWeight)

        if seconds <= 0 {
            HStack(alignment: .firstTextBaseline, spacing: 2) {
                Text("0").font(numFont).foregroundStyle(.primary)
                Text(bookDockText("分钟")).font(unitFont).foregroundStyle(.secondary)
            }
        } else if seconds < 60 {
            HStack(alignment: .firstTextBaseline, spacing: 2) {
                Text("< 1").font(numFont).foregroundStyle(.primary)
                Text(bookDockText("分钟")).font(unitFont).foregroundStyle(.secondary)
            }
        } else {
            let totalMinutes = seconds / 60
            let hours = totalMinutes / 60
            let remMinutes = totalMinutes % 60
            HStack(alignment: .firstTextBaseline, spacing: 2) {
                if hours > 0 {
                    Text("\(hours)").font(numFont).foregroundStyle(.primary)
                    Text(bookDockText("小时")).font(unitFont).foregroundStyle(.secondary)
                    if remMinutes > 0 && hours < 100 {
                        Text("\(remMinutes)").font(numFont).foregroundStyle(.primary)
                            .padding(.leading, 2)
                        Text(bookDockText("分")).font(unitFont).foregroundStyle(.secondary)
                    }
                } else {
                    Text("\(remMinutes)").font(numFont).foregroundStyle(.primary)
                    Text(bookDockText("分钟")).font(unitFont).foregroundStyle(.secondary)
                }
            }
        }
    }
}

func formatArchiveDuration(_ seconds: Int) -> String {
    guard seconds > 0 else { return bookDockText("0分钟") }
    let totalMinutes = seconds / 60
    if totalMinutes < 1 {
        return bookDockText("< 1分钟")
    }
    let hours = totalMinutes / 60
    let remMinutes = totalMinutes % 60
    if hours == 0 {
        return bookDockText("\(remMinutes)分钟")
    }
    if remMinutes == 0 || hours >= 100 {
        return bookDockText("\(hours)小时")
    }
    return bookDockText("\(hours)小时\(remMinutes)分")
}

struct ArchiveDataExportSheet: View {
    private enum Source: String, CaseIterable, Identifiable {
        case instance, device
        var id: String { rawValue }
    }

    private struct ExportedFile: Identifiable {
        let id = UUID()
        let file: CatalogFile
    }

    @Bindable var model: AppModel
    let bookEntry: ArchiveBookEntry?

    @Environment(\.dismiss) private var dismiss
    @State private var source: Source = .instance
    @State private var scope: ArchiveScope = .all
    @State private var format: ArchiveExportFormat = .json
    @State private var exporting = false
    @State private var exportedFile: ExportedFile?
    @State private var errorMessage: String?

    private var canChooseSource: Bool {
        bookEntry == nil && model.isConnected && model.server != nil
    }

    private var availableFormats: [ArchiveExportFormat] {
        switch scope {
        case .all: return [.json, .markdown]
        case .time: return [.json, .csv]
        case .notes: return [.json, .markdown, .text, .csv]
        }
    }

    var body: some View {
        NavigationStack {
            Form {
                if canChooseSource {
                    Section(bookDockText("数据来源")) {
                        Picker(bookDockText("数据来源"), selection: $source) {
                            Text(bookDockText("云端账号")).tag(Source.instance)
                            Text(bookDockText("本机")).tag(Source.device)
                        }
                        .pickerStyle(.segmented)
                    }
                }

                Section {
                    Picker(bookDockText("导出范围"), selection: $scope) {
                        Text(bookDockText("全部")).tag(ArchiveScope.all)
                        Text(bookDockText("仅阅读时长")).tag(ArchiveScope.time)
                        Text(bookDockText("仅笔记与书评")).tag(ArchiveScope.notes)
                    }

                    Picker(bookDockText("导出格式"), selection: $format) {
                        ForEach(availableFormats, id: \.self) { item in
                            Text(formatLabel(item)).tag(item)
                        }
                    }
                    .onChange(of: scope) { _, _ in
                        if !availableFormats.contains(format) {
                            format = .json
                        }
                    }
                } footer: {
                    Text(bookDockText("导出文件仅用于备份与查看，暂不支持原样回导。"))
                }

                Section {
                    Button {
                        Task { await runExport() }
                    } label: {
                        HStack {
                            Spacer()
                            if exporting {
                                ProgressView()
                            } else {
                                Text(bookDockText("导出"))
                                    .fontWeight(.semibold)
                            }
                            Spacer()
                        }
                    }
                    .disabled(exporting)
                }
            }
            .navigationTitle(bookDockText(bookEntry == nil ? "导出阅读档案" : "导出本书档案"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) {
                        dismiss()
                    }
                    .disabled(exporting)
                }
            }
            .onAppear {
                if !model.isConnected || model.server == nil {
                    source = .device
                }
            }
            .sheet(item: $exportedFile) { item in
                ArchiveExportShareSheet(url: item.file.url) {
                    try? FileManager.default.removeItem(at: item.file.url)
                    dismiss()
                }
            }
            .alert(bookDockText("书坞"), isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
                Button(bookDockText("好"), role: .cancel) {}
            } message: {
                Text(errorMessage ?? "")
            }
        }
        .tint(.primary)
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }

    private func formatLabel(_ item: ArchiveExportFormat) -> String {
        switch item {
        case .json: return "JSON"
        case .markdown: return "Markdown"
        case .text: return bookDockText("纯文本")
        case .csv: return "CSV"
        }
    }

    private func runExport() async {
        exporting = true
        defer { exporting = false }
        do {
            let file: CatalogFile
            if let entry = bookEntry {
                if entry.isImported {
                    file = try ArchiveTransfer.exportDeviceArchive(scope: scope, importedID: entry.id, format: format)
                } else if let deviceID = entry.deviceBookID {
                    file = try ArchiveTransfer.exportDeviceArchive(scope: scope, bookID: deviceID, format: format)
                } else if let serverBookID = entry.serverBookID, let server = model.server {
                    file = try await ArchiveTransfer.exportInstanceArchive(scope: scope, bookID: serverBookID, server: server, format: format)
                } else {
                    throw ReaderServiceError.unavailable
                }
            } else if source == .instance, let server = model.server {
                file = try await ArchiveTransfer.exportInstanceArchive(scope: scope, server: server, format: format)
            } else {
                file = try ArchiveTransfer.exportDeviceArchive(scope: scope, format: format)
            }
            exportedFile = ExportedFile(file: file)
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }
}

private struct ArchiveExportShareSheet: UIViewControllerRepresentable {
    let url: URL
    let onDismiss: () -> Void

    func makeUIViewController(context: Context) -> UIActivityViewController {
        let controller = UIActivityViewController(activityItems: [url], applicationActivities: nil)
        controller.completionWithItemsHandler = { _, _, _, _ in
            onDismiss()
        }
        return controller
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

struct ArchiveImportSheet: View {
    fileprivate struct PreviewPayload: Identifiable, Hashable {
        let id = UUID()
        let source: ReadingImportSource
        let weReadChannel: WeReadImportChannel
        let serverPreview: ArchiveImportPreview?
        let devicePreview: DeviceHistoryImport.Preview?
        let legadoFileURL: URL?
        var account: ServerAccount? = nil
        var deviceWeReadCatalog: DeviceWeReadImport.Catalog? = nil

        static func == (lhs: Self, rhs: Self) -> Bool { lhs.id == rhs.id }
        func hash(into hasher: inout Hasher) { hasher.combine(id) }
    }

    @Bindable var model: AppModel
    @Environment(\.dismiss) private var dismiss

    @State private var source: ReadingImportSource
    @State private var weReadChannel: WeReadImportChannel = .skill
    @State private var skillConfigured: Bool?
    @State private var legadoFileURL: URL?
    @State private var legadoFileName: String?
    @State private var legadoFileSize: Int64?
    @State private var showFileImporter = false
    @State private var busy = false
    @State private var errorMessage: String?
    @State private var previewPayload: PreviewPayload?

    private let previewUsingServerOverride: Bool?

    init(model: AppModel) {
        self.model = model
        self.previewUsingServerOverride = nil
        let savedSource = UserDefaults.standard.string(forKey: "bd-reading-import-source")
        let initialSource: ReadingImportSource = savedSource == "legado" ? .legado : .weread
        let savedChannel = UserDefaults.standard.string(forKey: "bd-reading-import-weread-channel")
        let initialChannel: WeReadImportChannel = savedChannel == "web" ? .web : .skill
        _source = State(initialValue: initialSource)
        _weReadChannel = State(initialValue: initialChannel)
    }

    fileprivate init(model: AppModel, previewUsingServer: Bool, previewSkillConfigured: Bool?) {
        self.model = model
        self.previewUsingServerOverride = previewUsingServer
        _source = State(initialValue: previewUsingServer ? .weread : .legado)
        _skillConfigured = State(initialValue: previewSkillConfigured)
    }

    private var usingServer: Bool {
        if let previewUsingServerOverride { return previewUsingServerOverride }
        guard let account = model.server?.account else { return false }
        return source != .weread || weReadChannel != .skill || !MetadataSourceOwner.usesDeviceKey(.weread, account: account)
    }

    private var isSkillBlocked: Bool {
        source == .weread && weReadChannel == .skill && skillConfigured == false
    }

    private var canPreview: Bool {
        guard !busy else { return false }
        if source == .legado {
            return legadoFileURL != nil
        }
        return !isSkillBlocked
    }

    var body: some View {
        NavigationStack {
            Form {
                sourceSection
                if source == .weread {
                    weReadChannelSection
                }
                if source == .legado {
                    legadoFileSection
                }
            }
            .navigationTitle(bookDockText("导入阅读档案"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) {
                        dismiss()
                    }
                    .disabled(busy)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button {
                        Task { await loadPreview() }
                    } label: {
                        if busy {
                            ProgressView()
                                .controlSize(.small)
                        } else {
                            Text(bookDockText("下一步"))
                                .fontWeight(.semibold)
                        }
                    }
                    .tint(.blue)
                    .disabled(!canPreview)
                }
            }
            .task(id: model.server?.account) {
                guard previewUsingServerOverride == nil else { return }
                if MetadataSourceOwner.usesDeviceKey(.weread, account: model.server?.account) {
                    skillConfigured = true
                } else if let server = model.server, let account = server.account {
                    if let cached = server.cachedMetadataConfigurationValue {
                        skillConfigured = cached.weread
                    }
                    if let config = try? await server.cachedMetadataConfiguration(), model.server?.account == account {
                        skillConfigured = config.weread
                    }
                } else {
                    skillConfigured = false
                }
            }
            .fileImporter(isPresented: $showFileImporter, allowedContentTypes: [.zip]) { result in
                handlePickedLegadoFile(result)
            }
            .navigationDestination(item: $previewPayload) { payload in
                ArchiveImportPreviewView(model: model, payload: payload) {
                    dismiss()
                }
            }
            .alert(bookDockText("书坞"), isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
                Button(bookDockText("好"), role: .cancel) {}
            } message: {
                Text(errorMessage ?? "")
            }
            .onDisappear {
                cleanupLegadoTempFile()
            }
        }
    }

    private var sourceSection: some View {
        Section(bookDockText("数据来源")) {
            Button {
                source = .weread
                UserDefaults.standard.set("weread", forKey: "bd-reading-import-source")
                errorMessage = nil
            } label: {
                HStack(spacing: 12) {
                    Image("metadata-weread")
                        .resizable()
                        .scaledToFit()
                        .frame(width: 24, height: 24)
                        .clipShape(RoundedRectangle(cornerRadius: 5, style: .continuous))
                    Text(bookDockText("微信读书"))
                        .foregroundStyle(.primary)
                    Spacer()
                    if source == .weread {
                        Image(systemName: "checkmark")
                            .fontWeight(.semibold)
                    }
                }
            }

            Button {
                source = .legado
                UserDefaults.standard.set("legado", forKey: "bd-reading-import-source")
                errorMessage = nil
            } label: {
                HStack(spacing: 12) {
                    Image("import-legado")
                        .resizable()
                        .scaledToFit()
                        .frame(width: 24, height: 24)
                    Text(bookDockText("Legado 备份"))
                        .foregroundStyle(.primary)
                    Spacer()
                    if source == .legado {
                        Image(systemName: "checkmark")
                            .fontWeight(.semibold)
                    }
                }
            }
        }
    }

    private var weReadChannelSection: some View {
        Group {
            Section(bookDockText("获取方式")) {
                Picker(bookDockText("获取方式"), selection: Binding(
                    get: { weReadChannel },
                    set: { next in
                        weReadChannel = next
                        UserDefaults.standard.set(next.rawValue, forKey: "bd-reading-import-weread-channel")
                    }
                )) {
                    Text("Skill").tag(WeReadImportChannel.skill)
                    Text(bookDockText("网页")).tag(WeReadImportChannel.web)
                }
                .pickerStyle(.segmented)
                .listRowInsets(EdgeInsets(top: 0, leading: 0, bottom: 0, trailing: 0))
                .listRowBackground(Color.clear)
            }

            if weReadChannel == .skill {
                Section {
                    if skillConfigured == false {
                        Label(bookDockText("未配置 Key，请前往设置 → 三方服务配置"), systemImage: "exclamationmark.triangle")
                            .font(.footnote)
                            .foregroundStyle(.orange)
                    } else {
                        Text(bookDockText(usingServer ? "使用设置中配置的 Key 同步笔记。" : "使用本机密钥导入划线和想法。整书书评可通过实例导入。"))
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                }
            } else {
                Section {
                    WeReadWebLoginSection(model: model, usingServer: usingServer, previewMode: previewUsingServerOverride != nil)
                } footer: {
                    if !usingServer {
                        Text(bookDockText("本机导入划线、想法和未分日的阅读总时长。逐日时长、完读记录和整书书评可通过实例导入。"))
                    }
                }
            }
        }
    }

    private var legadoFileSection: some View {
        Section(bookDockText("Legado 备份")) {
            if let fileName = legadoFileName {
                HStack(spacing: 12) {
                    Image(systemName: "doc.zipper")
                        .font(.title3)
                        .foregroundStyle(.secondary)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(fileName)
                            .font(.subheadline.weight(.medium))
                            .lineLimit(1)
                        if let fileSize = legadoFileSize {
                            Text(ByteCountFormatter.string(fromByteCount: fileSize, countStyle: .file))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    Spacer()
                    Button {
                        cleanupLegadoTempFile()
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .foregroundStyle(.secondary)
                    }
                    .buttonStyle(.plain)
                    .disabled(busy)
                }
            } else {
                Button {
                    showFileImporter = true
                } label: {
                    Label(bookDockText("选择 Legado 备份 (.zip)"), systemImage: "folder")
                }
            }
        }
    }

    private func handlePickedLegadoFile(_ result: Result<URL, Error>) {
        let pickedURL: URL
        do {
            pickedURL = try result.get()
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
            return
        }
        let access = pickedURL.startAccessingSecurityScopedResource()
        defer { if access { pickedURL.stopAccessingSecurityScopedResource() } }

        do {
            cleanupLegadoTempFile()
            let tempURL = FileManager.default.temporaryDirectory
                .appendingPathComponent("bookdock-legado-\(UUID().uuidString)")
                .appendingPathExtension("zip")
            try FileManager.default.copyItem(at: pickedURL, to: tempURL)
            let attrs = try? FileManager.default.attributesOfItem(atPath: tempURL.path)
            legadoFileURL = tempURL
            legadoFileName = pickedURL.lastPathComponent
            legadoFileSize = (attrs?[.size] as? NSNumber)?.int64Value
            errorMessage = nil
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func cleanupLegadoTempFile() {
        if let url = legadoFileURL {
            try? FileManager.default.removeItem(at: url)
        }
        legadoFileURL = nil
        legadoFileName = nil
        legadoFileSize = nil
    }

    private func loadPreview() async {
        guard canPreview else { return }
        busy = true
        defer { busy = false }
        errorMessage = nil
        let channel = weReadChannel

        do {
            if usingServer, let server = model.server, let account = server.account {
                if source == .weread {
                    let preview = try await server.weReadImportBooks(channel: channel, scope: .all)
                    guard model.server === server, server.account == account, !Task.isCancelled else { return }
                    previewPayload = PreviewPayload(
                        source: .weread,
                        weReadChannel: channel,
                        serverPreview: preview,
                        devicePreview: nil,
                        legadoFileURL: nil,
                        account: account
                    )
                } else if let fileURL = legadoFileURL {
                    let saved = UserDefaults.standard.string(forKey: ArchiveImportPreviewView.scopeStorageKey).flatMap(ArchiveScope.init(rawValue:)) ?? .all
                    let preview = try await server.previewLegadoImport(fileURL, scope: saved)
                    guard model.server === server, server.account == account, !Task.isCancelled else { return }
                    previewPayload = PreviewPayload(
                        source: .legado,
                        weReadChannel: .skill,
                        serverPreview: preview,
                        devicePreview: nil,
                        legadoFileURL: fileURL,
                        account: account
                    )
                }
            } else if source == .weread {
                let catalog = try await DeviceWeReadImport.shared.fetchBookList(channel: channel)
                guard !Task.isCancelled else { return }
                previewPayload = PreviewPayload(
                    source: .weread,
                    weReadChannel: channel,
                    serverPreview: catalog.preview,
                    devicePreview: nil,
                    legadoFileURL: nil,
                    deviceWeReadCatalog: catalog
                )
            } else if let fileURL = legadoFileURL {
                let preview = try await DeviceHistoryImport.previewLegado(fileURL)
                previewPayload = PreviewPayload(
                    source: .legado,
                    weReadChannel: .skill,
                    serverPreview: nil,
                    devicePreview: preview,
                    legadoFileURL: fileURL
                )
            }
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }
}

private struct WeReadWebLoginSection: View {
    private struct ShareableQRImage: Identifiable {
        let id = UUID()
        let image: UIImage
    }

    @Bindable var model: AppModel
    var usingServer = true
    var previewMode = false

    @State private var checkingSession = false
    @State private var sessionStatus: WeReadSessionStatus?
    @State private var loginID: String?
    @State private var qrImage: UIImage?
    @State private var shareQR: ShareableQRImage?
    @State private var busy = false
    @State private var statusMessage: String?
    @State private var pollTask: Task<Void, Never>?

    private var isConnectedSession: Bool {
        sessionStatus?.configured == true && sessionStatus?.valid != false
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 10) {
                Circle()
                    .fill(statusDotColor)
                    .frame(width: 8, height: 8)

                Text(statusLabel)
                    .font(.subheadline)
                    .foregroundStyle(.primary)
                    .lineLimit(1)

                Spacer()

                if checkingSession {
                    ProgressView()
                        .controlSize(.small)
                } else if isConnectedSession {
                    Button(bookDockText("退出")) {
                        Task { await disconnectSession() }
                    }
                    .font(.subheadline)
                    .disabled(busy)
                } else if qrImage == nil {
                    Button(bookDockText("微信扫码登录")) {
                        Task { await startQRLogin() }
                    }
                    .font(.subheadline.weight(.medium))
                    .disabled(busy)
                }
            }

            if let qrImage {
                VStack(spacing: 10) {
                    Image(uiImage: qrImage)
                        .interpolation(.none)
                        .resizable()
                        .scaledToFit()
                        .frame(width: 132, height: 132)
                        .padding(6)
                        .background(Color.white, in: RoundedRectangle(cornerRadius: 8, style: .continuous))

                    Text(bookDockText("请用微信扫描二维码并在手机上确认登录。此二维码短时有效。"))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)

                    HStack(spacing: 10) {
                        Button {
                            shareQR = ShareableQRImage(image: qrImage)
                        } label: {
                            HStack(spacing: 4) {
                                Image(systemName: "square.and.arrow.up")
                                Text(bookDockText("分享二维码"))
                            }
                            .font(.caption.weight(.medium))
                        }
                        .buttonStyle(.bordered)
                        .controlSize(.small)

                        Button {
                            Task { await startQRLogin() }
                        } label: {
                            HStack(spacing: 4) {
                                Image(systemName: "arrow.clockwise")
                                Text(bookDockText("重新生成"))
                            }
                            .font(.caption.weight(.medium))
                        }
                        .buttonStyle(.bordered)
                        .controlSize(.small)
                        .disabled(busy)
                    }
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 4)
            }

            if let statusMessage {
                Text(statusMessage)
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
        .padding(.vertical, 4)
        .task {
            guard !previewMode else { return }
            await refreshSession()
        }
        .onDisappear {
            pollTask?.cancel()
            pollTask = nil
        }
        .sheet(item: $shareQR) { item in
            ArchiveShareImageSheet(image: item.image)
        }
    }

    private var statusDotColor: Color {
        if checkingSession { return Color.secondary.opacity(0.4) }
        if isConnectedSession { return .green }
        if qrImage != nil { return .orange }
        return Color.secondary.opacity(0.4)
    }

    private var statusLabel: String {
        if checkingSession {
            return bookDockText("正在检查登录状态…")
        }
        if isConnectedSession {
            let vid = sessionStatus?.vid ?? ""
            return bookDockText("已登录账号 \(vid)")
        }
        if qrImage != nil {
            return bookDockText("等待微信扫码确认…")
        }
        return bookDockText("未登录微信读书账号")
    }

    private func refreshSession() async {
        checkingSession = true
        defer { checkingSession = false }
        if usingServer, let server = model.server {
            sessionStatus = try? await server.weReadSessionStatus()
        } else {
            sessionStatus = await DeviceWeReadImport.shared.verifySession()
        }
    }

    private func disconnectSession() async {
        busy = true
        defer { busy = false }
        do {
            if usingServer, let server = model.server {
                try await server.disconnectWeReadSession()
            } else {
                try DeviceWeReadImport.shared.disconnectSession()
            }
            sessionStatus = WeReadSessionStatus(configured: false, vid: nil, updatedAt: nil, valid: false)
            statusMessage = bookDockText("已解除微信读书网页登录态。")
        } catch {
            statusMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func startQRLogin() async {
        pollTask?.cancel()
        busy = true
        statusMessage = nil
        defer { busy = false }

        do {
            if usingServer, let server = model.server {
                let started = try await server.startWeReadLogin()
                loginID = started.id
                qrImage = makeQRCodeImage(from: started.confirmUrl.absoluteString)
                startPolling(id: started.id)
            } else {
                let challenge = try await DeviceWeReadImport.shared.startQRLogin()
                loginID = challenge.uid
                qrImage = makeQRCodeImage(from: challenge.confirmURL.absoluteString)
                startDeviceQRPolling(challenge: challenge)
            }
        } catch {
            statusMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func startDeviceQRPolling(challenge: DeviceWeReadImport.QRChallenge) {
        pollTask?.cancel()
        pollTask = Task {
            do {
                let status = try await DeviceWeReadImport.shared.finishQRLogin(challenge: challenge)
                guard !Task.isCancelled else { return }
                qrImage = nil
                loginID = nil
                sessionStatus = status
                statusMessage = bookDockText("扫码成功，登录态已保存到本机钥匙串。")
            } catch is CancellationError {
                return
            } catch let error as DeviceWeReadError where error == .timeout {
                qrImage = nil
                statusMessage = bookDockText("二维码已过期，请重新获取。")
            } catch {
                qrImage = nil
                statusMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }

    private func startPolling(id: String) {
        pollTask?.cancel()
        pollTask = Task {
            while !Task.isCancelled {
                try? await Task.sleep(for: .milliseconds(1200))
                guard !Task.isCancelled, let server = model.server else { return }
                do {
                    let result = try await server.weReadLoginStatus(id)
                    switch result.status {
                    case .pending:
                        continue
                    case .complete:
                        qrImage = nil
                        loginID = nil
                        sessionStatus = result.session
                        if sessionStatus == nil {
                            await refreshSession()
                        }
                        return
                    case .expired:
                        qrImage = nil
                        statusMessage = bookDockText("二维码已过期，请重新获取。")
                        return
                    case .failed:
                        qrImage = nil
                        statusMessage = bookDockText("登录失败，请重试。")
                        return
                    }
                } catch {
                    if !Task.isCancelled {
                        statusMessage = BookDockServer.userFacingMessage(for: error)
                    }
                    return
                }
            }
        }
    }

    private func makeQRCodeImage(from string: String) -> UIImage? {
        let context = CIContext()
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(string.utf8)
        filter.correctionLevel = "M"
        guard let outputImage = filter.outputImage else { return nil }
        let transformed = outputImage.transformed(by: CGAffineTransform(scaleX: 8, y: 8))
        guard let cgImage = context.createCGImage(transformed, from: transformed.extent) else { return nil }
        return UIImage(cgImage: cgImage)
    }
}

private struct ArchiveImportPreviewView: View {
    private enum BookFilter: String, CaseIterable, Identifiable {
        case all, new, imported, mounted
        var id: String { rawValue }
    }

    private enum SortField: String, CaseIterable, Identifiable {
        case lastReadAt, lastNoteAt, noteCount, title
        var id: String { rawValue }
    }

    @Bindable var model: AppModel
    let payload: ArchiveImportSheet.PreviewPayload
    let onCompleted: () -> Void

    @State private var scope: ArchiveScope = .all
    @State private var serverPreview: ArchiveImportPreview?
    @State private var locallyImportedKeys: Set<String> = []
    @State private var selectedKeys: Set<String> = []
    @State private var filter: BookFilter = .all
    @State private var searchQuery = ""
    @State private var sortField: SortField = .lastReadAt
    @State private var sortAscending = false
    @State private var busy = false
    @State private var errorMessage: String?
    @State private var conflictsToShow: [ReadingImportResult.Conflict] = []
    @State private var showConflicts = false

    static let scopeStorageKey = "bd-reading-import-scope"

    private struct SavedSortPreference: Codable {
        let field: String
        let direction: String
    }

    private static func sortStorageKey(for payload: ArchiveImportSheet.PreviewPayload) -> String {
        let channel = payload.source == .legado ? "legado" : payload.weReadChannel.rawValue
        return "bd-reading-import-sort-\(channel)"
    }

    init(model: AppModel, payload: ArchiveImportSheet.PreviewPayload, onCompleted: @escaping () -> Void) {
        self.model = model
        self.payload = payload
        self.onCompleted = onCompleted
        _serverPreview = State(initialValue: payload.serverPreview)

        let savedScopeRaw = UserDefaults.standard.string(forKey: Self.scopeStorageKey)
        let savedScope = savedScopeRaw.flatMap(ArchiveScope.init(rawValue:)) ?? .all
        _scope = State(initialValue: payload.source == .legado ? (payload.serverPreview?.scope ?? savedScope) : savedScope)

        let sortKey = Self.sortStorageKey(for: payload)
        if let data = UserDefaults.standard.data(forKey: sortKey),
           let decoded = try? JSONDecoder().decode(SavedSortPreference.self, from: data),
           let field = SortField(rawValue: decoded.field) {
            _sortField = State(initialValue: field)
            _sortAscending = State(initialValue: decoded.direction == "asc")
        }

        if let devicePreview = payload.devicePreview {
            _selectedKeys = State(initialValue: Set(devicePreview.entries.map(\.id)))
        }
    }

    private func persistSortPreference() {
        let sortKey = Self.sortStorageKey(for: payload)
        let pref = SavedSortPreference(field: sortField.rawValue, direction: sortAscending ? "asc" : "desc")
        if let data = try? JSONEncoder().encode(pref) {
            UserDefaults.standard.set(data, forKey: sortKey)
        }
    }

    private var isServerMode: Bool {
        payload.serverPreview != nil
    }

    private var showScopeControl: Bool {
        payload.source == .legado || (payload.source == .weread && payload.weReadChannel == .web)
    }

    private var activeScope: ArchiveScope {
        payload.source == .weread && payload.weReadChannel == .skill ? .all : scope
    }

    private var coverProxyServer: BookDockServer? {
        guard let account = payload.account, let server = model.server, server.account == account else { return nil }
        return server
    }

    private var navigationTitleText: String {
        bookDockText(payload.source == .weread ? "导入微信读书" : "导入 Legado 备份")
    }

    private func effectiveStatus(for item: ArchiveImportBook) -> String {
        if locallyImportedKeys.contains(item.bookKey) && item.status != "mounted" {
            return "imported"
        }
        return item.status
    }

    private var filteredServerItems: [ArchiveImportBook] {
        let base = serverPreview?.items ?? []
        let byStatus = base.filter { item in
            let status = effectiveStatus(for: item)
            switch filter {
            case .all: return true
            case .new: return status == "new"
            case .imported: return status == "imported" || status == "mounted"
            case .mounted: return status == "mounted"
            }
        }
        let query = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let byQuery = query.isEmpty ? byStatus : byStatus.filter {
            $0.title.lowercased().contains(query) || ($0.author?.lowercased().contains(query) ?? false)
        }
        return byQuery.sorted { lhs, rhs in
            let cmp: ComparisonResult
            switch sortField {
            case .title:
                cmp = lhs.title.localizedStandardCompare(rhs.title)
            case .lastReadAt:
                cmp = compareOptionalInt(lhs.lastReadAt, rhs.lastReadAt)
            case .lastNoteAt:
                cmp = compareOptionalInt(lhs.lastNoteAt, rhs.lastNoteAt)
            case .noteCount:
                let l = lhs.notes + lhs.reviews
                let r = rhs.notes + rhs.reviews
                cmp = l == r ? .orderedSame : (l < r ? .orderedAscending : .orderedDescending)
            }
            if cmp == .orderedSame {
                return lhs.title.localizedStandardCompare(rhs.title) == .orderedAscending
            }
            return sortAscending ? (cmp == .orderedAscending) : (cmp == .orderedDescending)
        }
    }

    private var filteredDeviceEntries: [DeviceHistoryImport.Entry] {
        let base = payload.devicePreview?.entries ?? []
        let query = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let byQuery = query.isEmpty ? base : base.filter {
            $0.title.lowercased().contains(query) || ($0.author?.lowercased().contains(query) ?? false)
        }
        return byQuery.sorted { lhs, rhs in
            let cmp: ComparisonResult
            switch sortField {
            case .title:
                cmp = lhs.title.localizedStandardCompare(rhs.title)
            case .lastReadAt, .lastNoteAt:
                cmp = compareOptionalInt(lhs.lastActivityAt, rhs.lastActivityAt)
            case .noteCount:
                cmp = lhs.marks.count == rhs.marks.count ? .orderedSame : (lhs.marks.count < rhs.marks.count ? .orderedAscending : .orderedDescending)
            }
            return sortAscending ? (cmp == .orderedAscending) : (cmp == .orderedDescending)
        }
    }

    private var selectableVisibleKeys: [String] {
        if isServerMode {
            return filteredServerItems.filter(\.selectable).map(\.bookKey)
        }
        return filteredDeviceEntries.map(\.id)
    }

    private var selectedSummaryText: String? {
        guard !selectedKeys.isEmpty else { return nil }
        if isServerMode {
            let picked = (serverPreview?.items ?? []).filter { selectedKeys.contains($0.bookKey) }
            let notes = picked.reduce(0) { $0 + $1.notes }
            let reviews = picked.reduce(0) { $0 + $1.reviews }
            let durations = picked.reduce(0) { $0 + $1.durationFacts }
            var parts = [bookDockText("已选 \(picked.count) 本")]
            if activeScope != .time && notes > 0 { parts.append(bookDockText("笔记 \(notes)")) }
            if activeScope != .time && reviews > 0 { parts.append(bookDockText("书评 \(reviews)")) }
            if activeScope != .notes && durations > 0 { parts.append(bookDockText("时长 \(durations)")) }
            return parts.joined(separator: " · ")
        } else {
            return bookDockText("已选 \(selectedKeys.count) 本")
        }
    }

    var body: some View {
        VStack(spacing: 0) {
            if showScopeControl {
                Picker(bookDockText("导入范围"), selection: Binding(get: { scope }, set: selectScope)) {
                    Text(bookDockText("全部")).tag(ArchiveScope.all)
                    Text(bookDockText("时长")).tag(ArchiveScope.time)
                    Text(bookDockText("笔记")).tag(ArchiveScope.notes)
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
                .disabled(busy)
            }

            if isServerMode {
                filterStrip
            }

            Divider()
            bookListContent
        }
        .searchable(text: $searchQuery, prompt: bookDockText("搜索书名或作者"))
        .navigationTitle(navigationTitleText)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                Menu {
                    ForEach(SortField.allCases) { field in
                        Button {
                            if sortField == field {
                                sortAscending.toggle()
                            } else {
                                sortField = field
                                sortAscending = field == .title
                            }
                            persistSortPreference()
                        } label: {
                            HStack {
                                Text(sortFieldLabel(field))
                                if sortField == field {
                                    Image(systemName: sortAscending ? "arrow.up" : "arrow.down")
                                }
                            }
                        }
                    }
                } label: {
                    Image(systemName: "arrow.up.arrow.down")
                }

                let visibleKeys = selectableVisibleKeys
                let allPicked = !visibleKeys.isEmpty && visibleKeys.allSatisfy { selectedKeys.contains($0) }
                Button(bookDockText(allPicked ? "取消全选" : "全选")) {
                    if allPicked {
                        selectedKeys.subtract(visibleKeys)
                    } else {
                        selectedKeys.formUnion(visibleKeys)
                    }
                }
                .disabled(visibleKeys.isEmpty || busy)
            }
        }
        .safeAreaInset(edge: .bottom) {
            bottomBar
        }
        .sheet(isPresented: $showConflicts) {
            ArchiveImportConflictsSheet(conflicts: conflictsToShow)
        }
        .alert(bookDockText("书坞"), isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
            Button(bookDockText("好"), role: .cancel) {}
        } message: {
            Text(errorMessage ?? "")
        }
    }

    private var filterStrip: some View {
        let base = serverPreview?.items ?? []
        return ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(BookFilter.allCases) { option in
                    let count = base.filter { item in
                        let status = effectiveStatus(for: item)
                        switch option {
                        case .all: return true
                        case .new: return status == "new"
                        case .imported: return status == "imported" || status == "mounted"
                        case .mounted: return status == "mounted"
                        }
                    }.count
                    let isSelected = filter == option
                    Button {
                        filter = option
                    } label: {
                        Text("\(filterLabel(option)) \(count)")
                            .font(.caption.weight(.medium))
                            .monospacedDigit()
                            .padding(.horizontal, 12)
                            .padding(.vertical, 6)
                            .background(
                                isSelected ? Color.primary : Color(.tertiarySystemFill),
                                in: Capsule()
                            )
                            .foregroundStyle(isSelected ? Color(.systemBackground) : Color.primary)
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 16)
            .padding(.bottom, 10)
        }
    }

    @ViewBuilder
    private var bookListContent: some View {
        if isServerMode {
            let items = filteredServerItems
            if items.isEmpty {
                ContentUnavailableView(bookDockText("没有符合条件的书"), systemImage: "books.vertical")
            } else {
                List(items) { item in
                    serverBookRow(item)
                }
                .listStyle(.plain)
            }
        } else {
            let entries = filteredDeviceEntries
            if entries.isEmpty {
                ContentUnavailableView(bookDockText("没有符合条件的书"), systemImage: "books.vertical")
            } else {
                List(entries) { entry in
                    deviceEntryRow(entry)
                }
                .listStyle(.plain)
            }
        }
    }

    private func serverBookRow(_ item: ArchiveImportBook) -> some View {
        let isSelected = selectedKeys.contains(item.bookKey)
        let status = effectiveStatus(for: item)
        return HStack(spacing: 12) {
            Button {
                guard item.selectable, !busy else { return }
                if isSelected { selectedKeys.remove(item.bookKey) }
                else { selectedKeys.insert(item.bookKey) }
            } label: {
                HStack(spacing: 12) {
                    Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                        .font(.title3)
                        .foregroundStyle(isSelected ? Color.blue : Color.secondary.opacity(0.6))

                    ImportBookCoverThumbnail(coverURL: item.coverUrl, server: coverProxyServer)

                    VStack(alignment: .leading, spacing: 3) {
                        Text(item.title)
                            .font(.body.weight(.medium))
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                        if let author = item.author, !author.isEmpty {
                            Text(author)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                    }
                    Spacer(minLength: 4)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(!item.selectable || busy)

            Button {
                Task { await importServerBooks([item.bookKey]) }
            } label: {
                Text(bookDockText(!item.selectable && status == "mounted" ? "已关联" : status == "new" ? "导入" : "更新"))
                    .font(.caption.weight(.medium))
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(Color(.tertiarySystemFill), in: Capsule())
            }
            .buttonStyle(.plain)
            .disabled(!item.selectable || busy)
        }
        .opacity(item.selectable ? 1 : 0.45)
    }

    private func deviceEntryRow(_ entry: DeviceHistoryImport.Entry) -> some View {
        let isSelected = selectedKeys.contains(entry.id)
        return Button {
            guard !busy else { return }
            if isSelected { selectedKeys.remove(entry.id) }
            else { selectedKeys.insert(entry.id) }
        } label: {
            HStack(spacing: 12) {
                Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                    .font(.title3)
                    .foregroundStyle(isSelected ? Color.primary : Color.secondary.opacity(0.6))

                VStack(alignment: .leading, spacing: 3) {
                    Text(entry.title)
                        .font(.body.weight(.medium))
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                    let parts = [
                        entry.author,
                        entry.marks.isEmpty ? nil : bookDockText("笔记 \(entry.marks.count)"),
                        entry.durationSeconds > 0 ? formatArchiveDuration(entry.durationSeconds) : nil
                    ].compactMap { $0 }
                    if !parts.isEmpty {
                        Text(parts.joined(separator: " · "))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
                Spacer()
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(busy)
    }

    private var bottomBar: some View {
        VStack(spacing: 0) {
            Divider()
            HStack(spacing: 12) {
                if let selectedSummaryText {
                    Text(selectedSummaryText)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                Spacer()
                Button {
                    if isServerMode {
                        Task { await importServerBooks(Array(selectedKeys)) }
                    } else {
                        Task { await importDeviceEntries() }
                    }
                } label: {
                    HStack(spacing: 6) {
                        if busy {
                            ProgressView()
                                .controlSize(.small)
                                .tint(.white)
                        }
                        Text(bookDockText("开始导入"))
                            .font(.subheadline.weight(.semibold))
                    }
                    .padding(.horizontal, 18)
                    .padding(.vertical, 4)
                }
                .buttonStyle(.borderedProminent)
                .tint(.blue)
                .controlSize(.regular)
                .disabled(selectedKeys.isEmpty || busy)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .background(.ultraThinMaterial)
        }
    }

    private func filterLabel(_ filter: BookFilter) -> String {
        switch filter {
        case .all: return bookDockText("全部")
        case .new: return bookDockText("未导入")
        case .imported: return bookDockText("已导入")
        case .mounted: return bookDockText("已关联")
        }
    }

    private func sortFieldLabel(_ field: SortField) -> String {
        switch field {
        case .lastReadAt: return bookDockText("最近阅读")
        case .lastNoteAt: return bookDockText("最近笔记")
        case .noteCount: return bookDockText("笔记数量")
        case .title: return bookDockText("书名")
        }
    }

    private func compareOptionalInt(_ lhs: Int?, _ rhs: Int?) -> ComparisonResult {
        switch (lhs, rhs) {
        case (.none, .none): return .orderedSame
        case (.none, .some): return sortAscending ? .orderedDescending : .orderedAscending
        case (.some, .none): return sortAscending ? .orderedAscending : .orderedDescending
        case (.some(let l), .some(let r)):
            return l == r ? .orderedSame : (l < r ? .orderedAscending : .orderedDescending)
        }
    }

    private func selectScope(_ next: ArchiveScope) {
        guard !busy, next != scope else { return }
        guard isServerMode, payload.source == .legado, let fileURL = payload.legadoFileURL else {
            scope = next
            UserDefaults.standard.set(next.rawValue, forKey: Self.scopeStorageKey)
            return
        }
        busy = true
        Task {
            defer { busy = false }
            do {
                guard let server = model.server, server.account == payload.account else { throw ServerError.status(403) }
                let preview = try await server.previewLegadoImport(fileURL, scope: next)
                guard model.server === server, server.account == payload.account, !Task.isCancelled else { return }
                guard preview.scope == next, preview.previewId != nil else { throw ReaderServiceError.unavailable }
                serverPreview = preview
                selectedKeys.removeAll()
                scope = next
                UserDefaults.standard.set(next.rawValue, forKey: Self.scopeStorageKey)
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }

    private func importServerBooks(_ bookKeys: [String]) async {
        guard !bookKeys.isEmpty, !busy else { return }
        busy = true
        errorMessage = nil
        defer { busy = false }

        do {
            if let account = payload.account {
                guard let server = model.server, server.account == account else { throw ServerError.status(403) }
                guard payload.source != .legado || serverPreview?.scope == activeScope else { throw ReaderServiceError.unavailable }
                var previewID = serverPreview?.previewId
                if previewID == nil {
                    if payload.source == .weread {
                        let preview = try await server.previewWeReadImport(
                            channel: payload.weReadChannel,
                            scope: activeScope,
                            bookKeys: bookKeys
                        )
                        previewID = preview.previewId
                    } else if let fileURL = payload.legadoFileURL {
                        let preview = try await server.previewLegadoImport(fileURL, scope: activeScope)
                        serverPreview = preview
                        previewID = preview.previewId
                    }
                }
                guard let previewID else { throw ReaderServiceError.unavailable }

                let result = try await server.importReadingHistory(
                    source: payload.source,
                    previewID: previewID,
                    bookKeys: bookKeys
                )
                locallyImportedKeys.formUnion(bookKeys)
                selectedKeys.subtract(bookKeys)
                await model.refreshArchive()
                if !result.conflicts.isEmpty {
                    conflictsToShow = result.conflicts
                    showConflicts = true
                }
            } else if let catalog = payload.deviceWeReadCatalog {
                let result = try await DeviceWeReadImport.shared.importBooks(
                    catalog: catalog,
                    scope: activeScope,
                    bookKeys: bookKeys
                )
                locallyImportedKeys.formUnion(result.imported)
                selectedKeys.subtract(result.imported)
                if !result.imported.isEmpty {
                    try? model.refreshReadingSummary()
                    await model.refreshArchive()
                }
                var notices: [String] = []
                if let failure = bookKeys.compactMap({ result.failures[$0] }).first {
                    notices.append(bookDockText("\(result.failures.count) 本未导入，可重试。"))
                    notices.append(failure)
                }
                if result.emptyCount > 0 {
                    notices.append(bookDockText("\(result.emptyCount) 本没有所选范围内可导入的记录。"))
                }
                if !notices.isEmpty { errorMessage = notices.joined(separator: "\n") }
            }
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func importDeviceEntries() async {
        guard let devicePreview = payload.devicePreview, !selectedKeys.isEmpty, !busy else { return }
        busy = true
        defer { busy = false }

        do {
            _ = try model.applyDeviceHistory(devicePreview, selectedIDs: selectedKeys, scope: scope)
            await model.refreshArchive()
            onCompleted()
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }
}

private struct ArchiveImportConflictsSheet: View {
    let conflicts: [ReadingImportResult.Conflict]
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                Section {
                    ForEach(conflicts, id: \.key) { conflict in
                        VStack(alignment: .leading, spacing: 6) {
                            if let chapter = conflict.chapter, !chapter.isEmpty {
                                Text(chapter)
                                    .font(.caption2)
                                    .foregroundStyle(.tertiary)
                            }
                            HStack(alignment: .top, spacing: 6) {
                                Text(bookDockText("当前："))
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(.secondary)
                                Text(conflict.localText)
                                    .font(.caption)
                                    .foregroundStyle(.primary)
                                    .lineLimit(3)
                            }
                            HStack(alignment: .top, spacing: 6) {
                                Text(bookDockText("导入："))
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(.secondary)
                                Text(conflict.incomingText)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(3)
                            }
                        }
                        .padding(.vertical, 4)
                    }
                } header: {
                    Text(bookDockText("检测到部分笔记与本地已有内容冲突，已为您保留本地记录："))
                        .textCase(nil)
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle(bookDockText("内容冲突"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("确认")) {
                        dismiss()
                    }
                    .fontWeight(.semibold)
                }
            }
        }
        .tint(.primary)
    }
}

private struct ArchiveShareImageSheet: UIViewControllerRepresentable {
    let image: UIImage

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: [image], applicationActivities: nil)
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

@MainActor
private final class ImportCoverMemoryCache {
    static let shared = ImportCoverMemoryCache()
    private let cache = NSCache<NSString, UIImage>()

    func image(for key: String) -> UIImage? {
        cache.object(forKey: key as NSString)
    }

    func set(_ image: UIImage, for key: String) {
        cache.setObject(image, forKey: key as NSString)
    }
}

private struct ImportBookCoverThumbnail: View {
    let coverURL: String?
    let server: BookDockServer?

    @State private var image: UIImage?

    private var needsProxy: Bool {
        guard let url = coverURL else { return false }
        return url.contains("_parsecover") || url.contains("qq.com") || url.contains("myqcloud.com")
    }

    var body: some View {
        ZStack {
            Color(.tertiarySystemFill)
            if let image {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFill()
            } else {
                Image(systemName: "book.closed")
                    .font(.caption)
                    .foregroundStyle(.tertiary)
            }
        }
        .frame(width: 30, height: 42)
        .clipShape(RoundedRectangle(cornerRadius: 4, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 4, style: .continuous)
                .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
        )
        .task(id: coverURL) {
            guard let raw = coverURL?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty else {
                image = nil
                return
            }
            if let cached = ImportCoverMemoryCache.shared.image(for: raw) {
                image = cached
                return
            }
            do {
                let data: Data
                if needsProxy, let server {
                    data = try await server.readingImportCoverProxy(url: raw)
                } else if let url = URL(string: raw), url.scheme == "https" || url.scheme == "http" {
                    let (fetched, response) = try await URLSession.shared.data(from: url)
                    guard (response as? HTTPURLResponse)?.statusCode == 200 else { return }
                    data = fetched
                } else {
                    return
                }
                let decoded = await DiskImageCache.decodeThumbnailAsync(data: data, maxPixelSize: 360)
                guard !Task.isCancelled, let decoded else { return }
                ImportCoverMemoryCache.shared.set(decoded, for: raw)
                image = decoded
            } catch {
                // Keep placeholder fallback when cover fetch fails.
            }
        }
    }
}

#if DEBUG
#Preview("档案首页") {
    ArchiveView(model: .preview(), isPreview: true)
}

#Preview("档案首页 · 首次加载失败") {
    let model = AppModel.preview(empty: true)
    model.archiveLoadError = bookDockText("网络连接异常，请检查网络后重试。")
    return ArchiveView(model: model, isPreview: true)
}

#Preview("档案首页 · 未设置阅读目标") {
    let model = AppModel.preview()
    model.appPreferences.readingGoals = ReadingGoalsConfig()
    return ArchiveView(model: model, isPreview: true)
}

#Preview("自定义模块") {
    ArchiveModuleSettingsSheet(model: .preview())
}

#Preview("导出阅读数据") {
    return ArchiveDataExportSheet(model: .preview(), bookEntry: nil)
}

#Preview("导入阅读记录 · 配置") {
    return ArchiveImportSheet(model: .preview(), previewUsingServer: true, previewSkillConfigured: false)
}

#Preview("导入阅读记录 · 选书预览") {
    let preview = ArchiveImportPreview(
        previewId: "preview-1",
        source: .weread,
        scope: .all,
        items: [
            ArchiveImportBook(
                bookKey: "b1", title: "三体", author: "刘慈欣", coverUrl: nil,
                status: "new", notes: 18, reviews: 1, durationFacts: 12,
                lastReadAt: 1_764_200_000_000, lastNoteAt: 1_764_180_000_000, selectable: true
            ),
            ArchiveImportBook(
                bookKey: "b2", title: "置身事内：中国政府与经济发展", author: "兰小欢", coverUrl: nil,
                status: "imported", notes: 9, reviews: 0, durationFacts: 6,
                lastReadAt: 1_764_100_000_000, lastNoteAt: nil, selectable: true
            ),
            ArchiveImportBook(
                bookKey: "b3", title: "Designing Data-Intensive Applications", author: "Martin Kleppmann", coverUrl: nil,
                status: "mounted", notes: 24, reviews: 1, durationFacts: 15,
                lastReadAt: 1_764_000_000_000, lastNoteAt: nil, selectable: true
            )
        ],
        skipped: 0,
        unprocessable: []
    )
    let payload = ArchiveImportSheet.PreviewPayload(
        source: .weread,
        weReadChannel: .web,
        serverPreview: preview,
        devicePreview: nil,
        legadoFileURL: nil
    )
    return NavigationStack {
        ArchiveImportPreviewView(model: .preview(), payload: payload) {}
    }
    .tint(.primary)
}

#Preview("导入阅读记录 · 内容冲突") {
    let conflicts = [
        ReadingImportResult.Conflict(
            key: "c1",
            kind: .idea,
            incomingText: "这是微信读书里最新修改的想法内容。",
            localText: "这是本机保留的旧想法内容。",
            chapter: "第三章 · 红岸基地",
            bookKey: "b1"
        )
    ]
    return ArchiveImportConflictsSheet(conflicts: conflicts)
}
#endif
