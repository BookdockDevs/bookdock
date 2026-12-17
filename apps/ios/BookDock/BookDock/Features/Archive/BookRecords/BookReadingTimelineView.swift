import SwiftUI

struct BookReadingTimelineView: View {
    let sessions: [ReaderTime]
    var daily: [BookDockServer.ReadingDailyItem] = []
    var completions: [ArchiveCompletionItem] = []
    var selectedDateFilter: String? = nil
    var onClearDateFilter: (() -> Void)? = nil
    var canAddTime: Bool = false
    var canMutateSessions: Bool = false
    var canMutateCompletions: Bool = false
    var hasMoreSessions: Bool = false
    var loadMoreError: String? = nil
    var onAddTime: (() -> Void)? = nil
    var onEditSession: ((ReaderTime) -> Void)? = nil
    var onDeleteSession: ((ReaderTime) -> Void)? = nil
    var onEditCompletion: ((ArchiveCompletionItem) -> Void)? = nil
    var onDeleteCompletion: ((ArchiveCompletionItem) -> Void)? = nil
    var onLoadMore: (() -> Void)? = nil

    @State private var expandedMonths: Set<String> = []
    @State private var initializedExpandedMonths = false
    @State private var expandedDays: Set<String> = []
    @State private var initializedExpandedDays = false

    private struct DayHistoryItem: Identifiable {
        let date: String
        let durationSeconds: Int
        let sessions: [ReaderTime]
        let completions: [ArchiveCompletionItem]
        var id: String { date }
    }

    private struct MonthHistoryGroup: Identifiable {
        let monthKey: String
        let title: String
        let totalSeconds: Int
        let days: [DayHistoryItem]
        var id: String { monthKey }
    }

    private var completionOrdinals: [String: Int] {
        let sorted = completions.sorted {
            if $0.completedAt != $1.completedAt { return $0.completedAt < $1.completedAt }
            return $0.createdAt < $1.createdAt
        }
        var map: [String: Int] = [:]
        for (index, item) in sorted.enumerated() {
            map[item.id] = index + 1
        }
        return map
    }

    private var monthGroups: [MonthHistoryGroup] {
        let sessionsByDate = Dictionary(grouping: sessions) { session in
            session.buckets.first?.date ?? session.date
        }
        var daySecondsMap = Dictionary(uniqueKeysWithValues: daily.map { ($0.date, $0.durationSeconds) })
        for (date, sum) in ReaderTime.dailyTotals(sessions) {
            daySecondsMap[date] = max(daySecondsMap[date] ?? 0, sum)
        }
        let completionsByDate = Dictionary(grouping: completions) { item in
            ReaderTime.dateString(item.completedAt, in: .current)
        }

        let allDates = Set(daySecondsMap.keys)
            .union(sessionsByDate.keys)
            .union(completionsByDate.keys)
            .filter { date in
                if let filter = selectedDateFilter { return date == filter }
                return true
            }
            .sorted(by: >)

        let currentYear = Calendar.current.component(.year, from: .now)
        var monthOrder: [String] = []
        var byMonth: [String: [DayHistoryItem]] = [:]

        for date in allDates {
            let sec = daySecondsMap[date] ?? 0
            let daySessions = (sessionsByDate[date] ?? []).sorted { ($0.startedAt ?? 0) > ($1.startedAt ?? 0) }
            let dayCompletions = (completionsByDate[date] ?? []).sorted { $0.completedAt > $1.completedAt }
            guard sec > 0 || !daySessions.isEmpty || !dayCompletions.isEmpty else { continue }
            let monthKey = String(date.prefix(7))
            if byMonth[monthKey] == nil { monthOrder.append(monthKey) }
            byMonth[monthKey, default: []].append(
                DayHistoryItem(
                    date: date,
                    durationSeconds: sec,
                    sessions: daySessions,
                    completions: dayCompletions
                )
            )
        }

        return monthOrder.map { key in
            let days = byMonth[key] ?? []
            let total = days.reduce(0) { $0 + $1.durationSeconds }
            return MonthHistoryGroup(
                monthKey: key,
                title: Self.formatMonthTitle(key, currentYear: currentYear),
                totalSeconds: total,
                days: days
            )
        }
    }

    private var shouldFlattenSingleMonth: Bool {
        if selectedDateFilter != nil { return true }
        return monthGroups.count == 1 && (monthGroups.first?.days.count ?? 0) <= 7
    }

    private func canEditSession(_ session: ReaderTime) -> Bool {
        session.source != "auto" && !(session.source == "legacy" && session.endedAt == nil)
    }

    var body: some View {
        let groups = monthGroups
        VStack(alignment: .leading, spacing: 10) {
            headerRow

            if groups.isEmpty {
                emptyState
            } else if shouldFlattenSingleMonth, let only = groups.first {
                let maxSeconds = max(1, only.days.map(\.durationSeconds).max() ?? 1)
                VStack(spacing: 8) {
                    ForEach(only.days) { day in
                        dayHistoryRow(day, maxSeconds: maxSeconds, showMonthInDate: true)
                    }
                }
                .padding(14)
                .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            } else {
                VStack(spacing: 10) {
                    ForEach(groups) { group in
                        monthHistoryCard(group)
                    }
                }
            }

            if hasMoreSessions, selectedDateFilter == nil {
                paginationFooter
            }
        }
        .onAppear {
            seedDefaultExpandedStateIfNeeded()
        }
        .onChange(of: monthGroups.first?.monthKey) { _, _ in
            seedDefaultExpandedStateIfNeeded()
        }
        .onChange(of: latestSessionDate) { _, _ in
            seedDefaultExpandedDaysIfNeeded()
        }
    }

    private var headerRow: some View {
        HStack(spacing: 8) {
            Text(bookDockText("阅读明细"))
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(.secondary)

            if let selectedDateFilter {
                HStack(spacing: 4) {
                    Text(selectedDateFilter)
                        .font(.caption2.weight(.medium).monospacedDigit())
                    if let onClearDateFilter {
                        Button(action: onClearDateFilter) {
                            Image(systemName: "xmark.circle.fill")
                                .font(.caption2)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(bookDockText("清除日期筛选"))
                    }
                }
                .foregroundStyle(Color.accentColor)
                .padding(.horizontal, 8)
                .padding(.vertical, 3)
                .background(Color.accentColor.opacity(0.12), in: Capsule())
            }

            Spacer()

            if canAddTime, let onAddTime {
                Button(action: onAddTime) {
                    HStack(spacing: 4) {
                        Image(systemName: "plus")
                            .font(.caption2.weight(.semibold))
                        Text(bookDockText("补录"))
                            .font(.caption.weight(.medium))
                    }
                    .foregroundStyle(.primary)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(Color(.secondarySystemGroupedBackground), in: Capsule())
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 4)
    }

    private var emptyState: some View {
        VStack(spacing: 12) {
            Image(systemName: "clock")
                .font(.title3)
                .foregroundStyle(.tertiary)
            Text(selectedDateFilter != nil
                 ? bookDockText("当天暂无阅读记录")
                 : bookDockText("暂无阅读时长记录"))
                .font(.subheadline)
                .foregroundStyle(.secondary)
            if selectedDateFilter == nil, canAddTime, let onAddTime {
                Button(bookDockText("补录阅读时长"), action: onAddTime)
                    .buttonStyle(.bordered)
                    .font(.subheadline)
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 32)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private func monthHistoryCard(_ group: MonthHistoryGroup) -> some View {
        let isExpanded = expandedMonths.contains(group.monthKey)
        let maxDaySeconds = max(1, group.days.map(\.durationSeconds).max() ?? 1)

        return VStack(alignment: .leading, spacing: 0) {
            Button {
                withAnimation(.easeInOut(duration: 0.2)) {
                    if isExpanded {
                        expandedMonths.remove(group.monthKey)
                    } else {
                        expandedMonths.insert(group.monthKey)
                    }
                }
            } label: {
                HStack(spacing: 8) {
                    Text(group.title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                    Spacer()
                    Text(bookDockText("\(formatArchiveDuration(group.totalSeconds)) · \(group.days.count) 天"))
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                    Image(systemName: "chevron.right")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.tertiary)
                        .rotationEffect(.degrees(isExpanded ? 90 : 0))
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 14)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if isExpanded {
                Divider()
                    .padding(.horizontal, 16)

                VStack(spacing: 8) {
                    ForEach(group.days) { day in
                        dayHistoryRow(day, maxSeconds: maxDaySeconds, showMonthInDate: false)
                    }
                }
                .padding(14)
            }
        }
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private var latestSessionDate: String? {
        monthGroups.lazy.flatMap(\.days).first(where: { !$0.sessions.isEmpty })?.date
    }

    private func dayHistoryRow(_ day: DayHistoryItem, maxSeconds: Int, showMonthInDate: Bool) -> some View {
        let ratio = CGFloat(day.durationSeconds) / CGFloat(maxSeconds)
        let dateLabel = showMonthInDate ? Self.formatMonthDay(day.date) : Self.formatDayOfMonth(day.date)
        let dateWidth: CGFloat = showMonthInDate ? 46 : 34
        let hasSessions = !day.sessions.isEmpty
        let isDayExpanded = selectedDateFilter != nil || expandedDays.contains(day.date)
        let barDurationText: String = {
            if day.sessions.count == 1, let single = day.sessions.first, day.durationSeconds == single.durationSeconds {
                return ReadingHistorySessionRow.formatDuration(single.durationSeconds)
            }
            return formatArchiveDuration(day.durationSeconds)
        }()

        return VStack(alignment: .leading, spacing: 6) {
            ForEach(day.completions) { completion in
                completionMilestoneRow(completion)
            }

            if day.durationSeconds > 0 || hasSessions {
                HStack(spacing: 10) {
                    Text(dateLabel)
                        .font(.caption.weight(.semibold).monospacedDigit())
                        .foregroundStyle(.secondary)
                        .frame(width: dateWidth, alignment: .leading)

                    Text(barDurationText)
                        .font(.subheadline.weight(.medium).monospacedDigit())
                        .foregroundStyle(.primary)

                    Spacer()

                    if hasSessions {
                        HStack(spacing: 4) {
                            Text(bookDockText("\(day.sessions.count) 次"))
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.tertiary)
                            if selectedDateFilter == nil {
                                Image(systemName: "chevron.right")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(.tertiary)
                                    .rotationEffect(.degrees(isDayExpanded ? 90 : 0))
                            }
                        }
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 9)
                .background {
                    GeometryReader { geo in
                        ZStack(alignment: .leading) {
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .fill(Color(.systemGroupedBackground))
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .fill(ArchiveTheme.chartAccent.opacity(0.14))
                                .frame(width: max(12, geo.size.width * ratio))
                        }
                    }
                }
                .contentShape(Rectangle())
                .onTapGesture {
                    guard hasSessions, selectedDateFilter == nil else { return }
                    withAnimation(.easeInOut(duration: 0.2)) {
                        if expandedDays.contains(day.date) {
                            expandedDays.remove(day.date)
                        } else {
                            expandedDays.insert(day.date)
                        }
                    }
                }

                if hasSessions, isDayExpanded {
                    VStack(alignment: .leading, spacing: 2) {
                        ForEach(day.sessions) { session in
                            Group {
                                if canMutateSessions, canEditSession(session) {
                                    Button {
                                        onEditSession?(session)
                                    } label: {
                                        ReadingHistorySessionRow(session: session)
                                    }
                                    .buttonStyle(.plain)
                                } else {
                                    ReadingHistorySessionRow(session: session)
                                }
                            }
                            .padding(.horizontal, 8)
                            .contextMenu {
                                if canMutateSessions {
                                    sessionContextMenu(session)
                                }
                            }
                        }
                    }
                    .padding(.leading, dateWidth + 4)
                }
            }
        }
    }

    private func completionMilestoneRow(_ completion: ArchiveCompletionItem) -> some View {
        let ordinal = completionOrdinals[completion.id] ?? 1
        let title = completions.count > 1
            ? String(format: bookDockText("第 %lld 次读完"), ordinal)
            : bookDockText("已读完")
        let dateText = Self.formatCompletionDate(completion.completedAt)

        return HStack(spacing: 8) {
            Image(systemName: "checkmark.seal.fill")
                .font(.caption)
                .foregroundStyle(ArchiveTheme.indigoAccent)

            Text(title)
                .font(.caption.weight(.semibold))
                .foregroundStyle(.primary)

            Spacer()

            Text(dateText)
                .font(.caption2.monospacedDigit())
                .foregroundStyle(.secondary)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(
            ArchiveTheme.indigoAccent.opacity(0.10),
            in: RoundedRectangle(cornerRadius: 10, style: .continuous)
        )
        .contentShape(Rectangle())
        .onTapGesture {
            guard canMutateCompletions else { return }
            onEditCompletion?(completion)
        }
        .contextMenu {
            if canMutateCompletions {
                if let onEditCompletion {
                    Button {
                        onEditCompletion(completion)
                    } label: {
                        Label(bookDockText("修改读完日期"), systemImage: "calendar")
                    }
                }
                if let onDeleteCompletion {
                    Button(role: .destructive) {
                        onDeleteCompletion(completion)
                    } label: {
                        Label(bookDockText("删除读完记录"), systemImage: "trash")
                    }
                }
            }
        }
    }

    @ViewBuilder
    private func sessionContextMenu(_ session: ReaderTime) -> some View {
        if canEditSession(session), let onEditSession {
            Button {
                onEditSession(session)
            } label: {
                Label(bookDockText("编辑"), systemImage: "pencil")
            }
        }

        if let onDeleteSession {
            Button(role: .destructive) {
                onDeleteSession(session)
            } label: {
                Label(bookDockText("删除"), systemImage: "trash")
            }
        }
    }

    @ViewBuilder
    private var paginationFooter: some View {
        if let loadMoreError {
            HStack(spacing: 8) {
                Text(loadMoreError)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                if let onLoadMore {
                    Button(bookDockText("重试"), action: onLoadMore)
                        .font(.caption.weight(.medium))
                }
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 12)
        } else {
            HStack {
                Spacer()
                ProgressView()
                Spacer()
            }
            .padding(.vertical, 12)
            .onAppear {
                onLoadMore?()
            }
        }
    }

    private func seedDefaultExpandedStateIfNeeded() {
        if !initializedExpandedMonths, let latest = monthGroups.first?.monthKey {
            expandedMonths = [latest]
            initializedExpandedMonths = true
        }
        seedDefaultExpandedDaysIfNeeded()
    }

    private func seedDefaultExpandedDaysIfNeeded() {
        guard !initializedExpandedDays, let latest = latestSessionDate else { return }
        expandedDays = [latest]
        initializedExpandedDays = true
    }

    private static func formatMonthDay(_ iso: String) -> String {
        let parts = iso.split(separator: "-")
        guard parts.count == 3, let m = Int(parts[1]), let d = Int(parts[2]) else { return iso }
        return "\(m)/\(d)"
    }

    private static func formatDayOfMonth(_ iso: String) -> String {
        let parts = iso.split(separator: "-")
        guard parts.count == 3, let d = Int(parts[2]) else { return iso }
        return bookDockText("\(d)日")
    }

    private static func formatMonthTitle(_ monthKey: String, currentYear: Int) -> String {
        let parts = monthKey.split(separator: "-")
        guard parts.count == 2, let y = Int(parts[0]), let m = Int(parts[1]) else { return monthKey }
        if y == currentYear {
            return bookDockText("\(m)月")
        }
        return bookDockText("\(String(y))年\(m)月")
    }

    private static func formatCompletionDate(_ ms: Int) -> String {
        let date = Date(timeIntervalSince1970: TimeInterval(ms) / 1000)
        return date.formatted(.dateTime.year().month(.twoDigits).day(.twoDigits))
    }
}

struct BookCompletionEditSheet: View {
    let completion: ArchiveCompletionItem
    let content: ReadingContent
    let server: BookDockServer?
    let onSaved: () async -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var dateValue: Date
    @State private var saving = false
    @State private var errorMessage: String?

    init(
        completion: ArchiveCompletionItem,
        content: ReadingContent,
        server: BookDockServer?,
        onSaved: @escaping () async -> Void
    ) {
        self.completion = completion
        self.content = content
        self.server = server
        self.onSaved = onSaved
        _dateValue = State(initialValue: Date(timeIntervalSince1970: TimeInterval(completion.completedAt) / 1000))
    }

    var body: some View {
        NavigationStack {
            Form {
                Section(bookDockText("读完日期")) {
                    DatePicker(
                        bookDockText("完成时间"),
                        selection: $dateValue,
                        in: ...Date.now,
                        displayedComponents: [.date]
                    )
                    .datePickerStyle(.graphical)
                }

                if let errorMessage {
                    Section {
                        Text(errorMessage)
                            .font(.caption)
                            .foregroundStyle(.red)
                    }
                }
            }
            .navigationTitle(bookDockText("修改读完日期"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) { dismiss() }
                        .disabled(saving)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("保存")) {
                        Task { await save() }
                    }
                    .fontWeight(.semibold)
                    .tint(.blue)
                    .disabled(saving)
                }
            }
        }
        .tint(.primary)
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .presentationBackground(Color(.systemGroupedBackground))
    }

    private func save() async {
        saving = true
        errorMessage = nil
        defer { saving = false }
        let completedAt = Int(dateValue.timeIntervalSince1970 * 1000)
        do {
            try await ArchiveCommands.updateCompletion(id: completion.id, completedAt: completedAt, content: content, server: server)
            dismiss()
            await onSaved()
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }
}

#if DEBUG
#Preview("阅读明细") {
    let tz = "Asia/Shanghai"
    let zone = TimeZone(identifier: tz) ?? .current
    let cal: Calendar = {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = zone
        return c
    }()
    let ms: (Int, Int, Int, Int) -> Int = { month, day, hour, minute in
        let comps = DateComponents(year: 2026, month: month, day: day, hour: hour, minute: minute)
        return Int((cal.date(from: comps) ?? .now).timeIntervalSince1970 * 1000)
    }

    let sampleSessions: [ReaderTime] = [
        ReaderTime(id: "s1", startedAt: ms(12, 17, 20, 7), endedAt: ms(12, 17, 20, 9), durationSeconds: 135, date: "2026-12-17", timezone: tz, source: "auto", startFraction: 0.07, endFraction: 0.07),
        ReaderTime(id: "s2", startedAt: ms(12, 17, 18, 47), endedAt: ms(12, 17, 18, 55), durationSeconds: 145, date: "2026-12-17", timezone: tz, source: "auto", startFraction: 0.231, endFraction: 0.231),
        ReaderTime(id: "s3", startedAt: ms(12, 17, 16, 31), endedAt: ms(12, 17, 16, 43), durationSeconds: 450, date: "2026-12-17", timezone: tz, source: "manual", startFraction: 0.232, endFraction: 0.245),
        ReaderTime(id: "s4", startedAt: ms(12, 4, 1, 54), endedAt: ms(12, 4, 2, 4), durationSeconds: 130, date: "2026-12-04", timezone: tz, source: "auto", startFraction: 0.231, endFraction: 0.232),
        ReaderTime(id: "s5", startedAt: ms(12, 3, 21, 2), endedAt: ms(12, 3, 21, 13), durationSeconds: 430, date: "2026-12-03", timezone: tz, source: "auto", startFraction: 0.227, endFraction: 0.231),
        ReaderTime(id: "s6", startedAt: ms(12, 3, 20, 40), endedAt: ms(12, 3, 20, 42), durationSeconds: 80, date: "2026-12-03", timezone: tz, source: "retroactive", startFraction: 0.224, endFraction: 0.227),
        ReaderTime(id: "s7", startedAt: ms(12, 2, 0, 50), endedAt: ms(12, 2, 0, 52), durationSeconds: 120, date: "2026-12-02", timezone: tz, source: "auto", startFraction: 0.184, endFraction: 0.184),
    ]

    ScrollView {
        BookReadingTimelineView(
            sessions: sampleSessions,
            canAddTime: true,
            canMutateSessions: true,
            onAddTime: {}
        )
        .padding(16)
    }
    .background(Color(.systemGroupedBackground))
}
#endif
