import SwiftUI
import UIKit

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

    private var visibleModules: [ArchiveModule] {
        model.appPreferences.visibleArchiveModules
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 24) {
                    if model.archiveOfflineFallback {
                        HStack(spacing: 8) {
                            Image(systemName: "wifi.slash")
                                .font(.caption)
                            Text(bookDockText("当前离线，仅显示本机阅读记录"))
                                .font(.caption)
                        }
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                    }

                    ForEach(visibleModules) { module in
                        switch module {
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
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle(bookDockText("档案"))
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        showModuleSettings = true
                    } label: {
                        Image(systemName: "slider.horizontal.3")
                    }
                    .accessibilityLabel(bookDockText("自定义模块"))
                }
            }
            .tint(.primary)
            .refreshable {
                guard !isPreview else { return }
                await model.refreshArchive()
            }
            .task {
                guard !isPreview else { return }
                await model.refreshArchive()
            }
            .sheet(isPresented: $showModuleSettings) {
                ArchiveModuleSettingsSheet(model: model)
            }
        }
    }

    private var readingNowSection: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(bookDockText("正在读"))
                .font(.headline)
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
                    }
                }
            }
            .padding(.horizontal, -20)
            .contentMargins(.horizontal, 20, for: .scrollContent)
        }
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
            return bookDockText("本周尚未开始阅读")
        }()

        let footerTrailing: String = {
            var parts: [String] = []
            if totalWords >= 10_000 {
                parts.append(String(format: "%.1f%@", Double(totalWords) / 10_000.0, bookDockText("万字")))
            }
            if notesCount > 0 {
                parts.append(bookDockText("\(notesCount) 条笔记"))
            }
            return parts.joined(separator: " · ")
        }()

        return VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .firstTextBaseline) {
                Text(bookDockText("阅读统计"))
                    .font(.headline)
                    .foregroundStyle(.primary)
                Spacer()
                NavigationLink {
                    ArchiveStatsDetailView(model: model, isPreview: isPreview)
                } label: {
                    HStack(spacing: 3) {
                        Text(bookDockText("详情"))
                        Image(systemName: "chevron.right")
                            .font(.caption2.weight(.semibold))
                    }
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                }
            }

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

                            Text(subtitleText)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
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
            }
            .buttonStyle(.plain)
        }
    }

    private var weeklyMiniBarChart: some View {
        let weekStart = AppModel.currentWeekRange().start
        let todayStr = AppModel.dayString(daysOffset: 0)
        let dailyMap = Dictionary(uniqueKeysWithValues: model.recentDailyReading.map { ($0.date, $0.durationSeconds) })
        let labels = [
            bookDockText("一"), bookDockText("二"), bookDockText("三"),
            bookDockText("四"), bookDockText("五"), bookDockText("六"), bookDockText("日")
        ]
        let days = (0..<7).map { offset -> (date: String, label: String, seconds: Int, isToday: Bool) in
            let date = AppModel.dayString(daysOffset: offset, from: weekStart)
            return (date, labels[offset], dailyMap[date] ?? 0, date == todayStr)
        }
        let maxSeconds = max(1, days.map(\.seconds).max() ?? 1)

        return HStack(alignment: .bottom, spacing: 7) {
            ForEach(days, id: \.date) { day in
                VStack(spacing: 5) {
                    let ratio = CGFloat(day.seconds) / CGFloat(maxSeconds)
                    RoundedRectangle(cornerRadius: 3.5, style: .continuous)
                        .fill(
                            day.seconds > 0
                                ? (day.isToday ? ArchiveTheme.chartAccent : ArchiveTheme.chartAccent.opacity(0.34))
                                : Color(.tertiarySystemFill)
                        )
                        .frame(width: 7, height: day.seconds > 0 ? max(8, 46 * ratio) : 4)
                        .frame(height: 46, alignment: .bottom)

                    Text(day.label)
                        .font(.system(size: 10, weight: day.isToday ? .semibold : .regular))
                        .foregroundStyle(day.isToday ? ArchiveTheme.chartAccent : .secondary)
                }
            }
        }
    }

    private var booksSection: some View {
        let allEntries = model.archiveBooks
        let previewEntries = Array(allEntries.prefix(5))

        return VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .firstTextBaseline) {
                Text(bookDockText("书籍档案"))
                    .font(.headline)
                    .foregroundStyle(.primary)
                Spacer()
                if !allEntries.isEmpty {
                    NavigationLink {
                        ArchiveBooksListView(model: model)
                    } label: {
                        HStack(spacing: 3) {
                            Text(bookDockText("查看全部"))
                            Image(systemName: "chevron.right")
                                .font(.caption2.weight(.semibold))
                        }
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    }
                }
            }

            if previewEntries.isEmpty {
                VStack(spacing: 8) {
                    Image(systemName: "text.book.closed")
                        .font(.title2)
                        .foregroundStyle(.tertiary)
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
}

private struct ArchiveReadingNowCard: View {
    let book: LibraryBookItem
    let server: BookDockServer?

    private var progressFraction: Double? {
        guard let progress = book.progress, progress > 0 else { return nil }
        let value = progress > 1 ? progress / 100 : progress
        return value > 0.005 ? min(1, max(0, value)) : nil
    }

    var body: some View {
        HStack(spacing: 12) {
            BookCoverView(book: book, server: server, compact: true)
                .frame(width: 44)
                .shadow(color: .black.opacity(0.08), radius: 4, y: 2)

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
        .frame(width: 224, alignment: .leading)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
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
        if entry.bookmarks > 0 && parts.count < 3 {
            parts.append(bookDockText("\(entry.bookmarks) 书签"))
        }
        return parts.isEmpty ? bookDockText("暂无统计") : parts.joined(separator: " · ")
    }

    var body: some View {
        HStack(spacing: 14) {
            BookCoverView(book: entry.previewLibraryItem, server: server, compact: true)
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
                    ForEach(ArchiveModule.allCases) { module in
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
                } footer: {
                    Text(bookDockText("关闭开关可隐藏档案首页中对应的模块。"))
                }
            }
            .listStyle(.insetGrouped)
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

    var body: some View {
        let numFont = Font.system(size: numberSize, weight: .bold, design: .rounded).monospacedDigit()
        let unitFont = Font.system(size: unitSize, weight: .medium)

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

#if DEBUG
#Preview("档案首页") {
    ArchiveView(model: .preview(), isPreview: true)
}

#Preview("自定义模块") {
    ArchiveModuleSettingsSheet(model: .preview())
}
#endif
