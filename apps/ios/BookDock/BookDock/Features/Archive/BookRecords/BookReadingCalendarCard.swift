import SwiftUI

struct BookReadingCalendarCard: View {
    let daily: [BookDockServer.ReadingDailyItem]
    let earliestDate: String?
    let completions: [ArchiveCompletionItem]
    @Binding var selectedDate: String?

    private enum CalendarItem: Identifiable {
        case month(key: String, year: Int, month: Int, label: String)
        case gap(key: String, count: Int)

        var id: String {
            switch self {
            case .month(let key, _, _, _): return key
            case .gap(let key, _): return key
            }
        }
    }

    private var secondsByDate: [String: Int] {
        var map: [String: Int] = [:]
        for item in daily {
            map[item.date, default: 0] += item.durationSeconds
        }
        return map
    }

    private var completionDates: Set<String> {
        Set(completions.map { ReaderTime.dateString($0.completedAt, in: .current) })
    }

    private var calendarItems: [CalendarItem] {
        let activeDates = Set(secondsByDate.filter { $0.value >= 60 }.keys)
            .union(completionDates)
            .union(earliestDate.map { [$0] } ?? [])
            .sorted()

        guard let firstDate = activeDates.first else { return [] }
        let currentMonth = String(AppModel.dayString(daysOffset: 0).prefix(7))
        let startMonth = String(firstDate.prefix(7))
        let lastActiveMonth = String((activeDates.last ?? firstDate).prefix(7))
        let endMonth = max(lastActiveMonth, currentMonth)

        guard let (startYear, startM) = Self.parseYearMonth(startMonth),
              let (endYear, endM) = Self.parseYearMonth(endMonth) else {
            return []
        }

        var activeMonths = Set(activeDates.map { String($0.prefix(7)) })
        activeMonths.insert(startMonth)
        activeMonths.insert(lastActiveMonth)

        var items: [CalendarItem] = []
        var curY = startYear
        var curM = startM
        var gapMonths = 0

        func lastYear() -> Int? {
            for existing in items.reversed() {
                if case .month(_, let y, _, _) = existing { return y }
            }
            return nil
        }

        while curY < endYear || (curY == endYear && curM <= endM) {
            let mStr = String(format: "%04d-%02d", curY, curM)
            let hasActivity = activeMonths.contains(mStr)

            if !hasActivity {
                gapMonths += 1
            } else {
                if gapMonths > 2 {
                    items.append(.gap(key: "gap-\(mStr)", count: gapMonths))
                } else {
                    for g in stride(from: gapMonths, through: 1, by: -1) {
                        var backM = curM - g
                        var backY = curY
                        while backM <= 0 {
                            backM += 12
                            backY -= 1
                        }
                        let backStr = String(format: "%04d-%02d", backY, backM)
                        let showYear = lastYear() != backY
                        let label = showYear ? "\(backY)年\(backM)月" : "\(backM)月"
                        items.append(.month(key: backStr, year: backY, month: backM, label: label))
                    }
                }
                gapMonths = 0
                let showYear = lastYear() != curY
                let label = showYear ? "\(curY)年\(curM)月" : "\(curM)月"
                items.append(.month(key: mStr, year: curY, month: curM, label: label))
            }

            curM += 1
            if curM > 12 {
                curM = 1
                curY += 1
            }
        }

        if gapMonths > 2 {
            items.append(.gap(key: "gap-end", count: gapMonths))
        }

        return items
    }

    private let weekdayHeaders = ["一", "二", "三", "四", "五", "六", "日"]

    var body: some View {
        let items = calendarItems
        let isSingleMonth = items.count == 1
        let secondsMap = secondsByDate
        let endDates = completionDates

        if !items.isEmpty {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    Text(bookDockText("阅读日历"))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.secondary)
                    Spacer()
                    if let selectedDate {
                        Button {
                            withAnimation(.easeInOut(duration: 0.16)) {
                                self.selectedDate = nil
                            }
                        } label: {
                            HStack(spacing: 4) {
                                Text(selectedDate)
                                    .font(.caption.monospacedDigit())
                                Image(systemName: "xmark.circle.fill")
                                    .font(.caption2)
                            }
                            .foregroundStyle(Color.accentColor)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 4)

                VStack(alignment: .leading, spacing: 14) {
                    if isSingleMonth, case let .month(key, year, month, label) = items[0] {
                        monthGrid(
                            monthKey: key,
                            year: year,
                            month: month,
                            label: label,
                            singleMonth: true,
                            secondsMap: secondsMap,
                            endDates: endDates
                        )
                    } else {
                        ScrollViewReader { proxy in
                            ScrollView(.horizontal, showsIndicators: false) {
                                HStack(alignment: .top, spacing: 20) {
                                    ForEach(items) { item in
                                        switch item {
                                        case .gap(_, let count):
                                            VStack(spacing: 4) {
                                                Text("···")
                                                    .font(.caption2)
                                                Text(bookDockText("间隔 \(count) 个月"))
                                                    .font(.caption2)
                                                    .fixedSize()
                                                Text("···")
                                                    .font(.caption2)
                                            }
                                            .foregroundStyle(.tertiary)
                                            .padding(.horizontal, 8)
                                            .padding(.vertical, 48)
                                            .id(item.id)

                                        case .month(let key, let year, let month, let label):
                                            monthGrid(
                                                monthKey: key,
                                                year: year,
                                                month: month,
                                                label: label,
                                                singleMonth: false,
                                                secondsMap: secondsMap,
                                                endDates: endDates
                                            )
                                            .frame(width: 214)
                                            .id(item.id)
                                        }
                                    }
                                }
                                .padding(.vertical, 2)
                            }
                            .onAppear {
                                if let lastID = items.last?.id {
                                    proxy.scrollTo(lastID, anchor: .trailing)
                                }
                            }
                        }
                    }

                    Divider()

                    HStack(spacing: 16) {
                        legendBadge(letter: "S", color: .teal, label: bookDockText("开始阅读"))
                        legendBadge(letter: "E", color: .orange, label: bookDockText("读完"))
                        HStack(spacing: 5) {
                            RoundedRectangle(cornerRadius: 4, style: .continuous)
                                .fill(ArchiveTheme.chartAccent)
                                .frame(width: 14, height: 14)
                            Text(bookDockText("已读"))
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                        }
                        Spacer()
                    }
                }
                .padding(16)
                .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                .contentShape(Rectangle())
                .onTapGesture {
                    if selectedDate != nil {
                        withAnimation(.easeInOut(duration: 0.16)) {
                            selectedDate = nil
                        }
                    }
                }
            }
        }
    }

    private func monthGrid(
        monthKey: String,
        year: Int,
        month: Int,
        label: String,
        singleMonth: Bool,
        secondsMap: [String: Int],
        endDates: Set<String>
    ) -> some View {
        let daysInMonth = Self.daysCount(year: year, month: month)
        let firstWeekday = Self.firstWeekdayOffset(year: year, month: month)
        let cellSize: CGFloat = singleMonth ? 34 : 26
        let columns = Array(repeating: GridItem(.flexible(), spacing: singleMonth ? 4 : 3), count: 7)

        return VStack(alignment: .leading, spacing: 8) {
            Text(label)
                .font(singleMonth ? .subheadline.weight(.semibold) : .caption.weight(.semibold))
                .foregroundStyle(.primary)

            LazyVGrid(columns: columns, spacing: singleMonth ? 6 : 4) {
                ForEach(weekdayHeaders, id: \.self) { day in
                    Text(day)
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(.tertiary)
                        .frame(height: 16)
                }

                ForEach(0..<firstWeekday, id: \.self) { _ in
                    Color.clear
                        .frame(height: cellSize)
                }

                ForEach(1...daysInMonth, id: \.self) { dayNum in
                    let dateStr = String(format: "%@-%02d", monthKey, dayNum)
                    let seconds = secondsMap[dateStr] ?? 0
                    let isReadingDay = seconds >= 60
                    let isStart = dateStr == earliestDate
                    let isEnd = endDates.contains(dateStr)
                    let isSelected = selectedDate == dateStr
                    let interactive = isReadingDay || isStart || isEnd

                    Button {
                        withAnimation(.easeInOut(duration: 0.16)) {
                            if interactive {
                                selectedDate = isSelected ? nil : dateStr
                            } else if selectedDate != nil {
                                selectedDate = nil
                            }
                        }
                    } label: {
                        Text(isStart ? "S" : isEnd ? "E" : "\(dayNum)")
                            .font((singleMonth ? Font.caption : Font.caption2)
                                .weight(isStart || isEnd ? .bold : isReadingDay ? .semibold : .regular)
                                .monospacedDigit())
                            .foregroundStyle(isStart || isEnd || isReadingDay ? Color.white : Color.secondary.opacity(0.55))
                            .frame(width: cellSize, height: cellSize)
                            .background {
                                RoundedRectangle(cornerRadius: singleMonth ? 9 : 7, style: .continuous)
                                    .fill(cellBackground(isStart: isStart, isEnd: isEnd, isReadingDay: isReadingDay))
                            }
                            .overlay {
                                if isSelected {
                                    RoundedRectangle(cornerRadius: singleMonth ? 9 : 7, style: .continuous)
                                        .strokeBorder(Color.primary, lineWidth: 2)
                                }
                            }
                    }
                    .buttonStyle(.plain)
                    .disabled(!interactive && selectedDate == nil)
                    .accessibilityLabel(dateStr)
                }
            }
        }
    }

    private func cellBackground(isStart: Bool, isEnd: Bool, isReadingDay: Bool) -> Color {
        if isStart { return .teal }
        if isEnd { return .orange }
        if isReadingDay { return ArchiveTheme.chartAccent }
        return .clear
    }

    private func legendBadge(letter: String, color: Color, label: String) -> some View {
        HStack(spacing: 5) {
            Text(letter)
                .font(.system(size: 10, weight: .bold))
                .foregroundStyle(.white)
                .frame(width: 14, height: 14)
                .background(color, in: RoundedRectangle(cornerRadius: 4, style: .continuous))
            Text(label)
                .font(.caption2)
                .foregroundStyle(.secondary)
        }
    }

    private static func parseYearMonth(_ value: String) -> (Int, Int)? {
        let parts = value.split(separator: "-")
        guard parts.count == 2, let y = Int(parts[0]), let m = Int(parts[1]), (1...12).contains(m) else { return nil }
        return (y, m)
    }

    private static func daysCount(year: Int, month: Int) -> Int {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = .current
        var comps = DateComponents()
        comps.year = year
        comps.month = month
        comps.day = 1
        guard let date = cal.date(from: comps), let range = cal.range(of: .day, in: .month, for: date) else { return 30 }
        return range.count
    }

    private static func firstWeekdayOffset(year: Int, month: Int) -> Int {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = .current
        var comps = DateComponents()
        comps.year = year
        comps.month = month
        comps.day = 1
        guard let date = cal.date(from: comps) else { return 0 }
        let weekday = cal.component(.weekday, from: date) // 1 = Sun, 2 = Mon, ...
        return (weekday + 5) % 7 // 0 = Mon ... 6 = Sun
    }
}
