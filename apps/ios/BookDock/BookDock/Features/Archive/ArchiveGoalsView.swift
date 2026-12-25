import SwiftUI
import UIKit

struct ReadingGoalMetric: Identifiable {
    enum Kind: String {
        case daily, weekly, yearlyBooks
    }

    let kind: Kind
    let label: String
    let heroTitle: String
    let currentSeconds: Int?
    let currentBooks: Int?
    let currentText: String
    let targetText: String
    let remainingText: String
    let ratio: Double
    let hasProgress: Bool
    let isCompleted: Bool
    let isPending: Bool

    var id: String { kind.rawValue }
    var clampedRatio: Double { min(max(ratio, 0), 1) }
}

private func formatGoalBooksTarget(_ count: Int) -> String {
    count == 1 ? bookDockText("1本") : bookDockText("\(count)本")
}

private func formatGoalBooksRemaining(_ remaining: Int) -> String {
    remaining == 1 ? bookDockText("还差 1 本") : bookDockText("还差 \(remaining) 本")
}

extension ReadingGoalSnapshot {
    var activeMetrics: [ReadingGoalMetric] {
        var items: [ReadingGoalMetric] = []

        if let targetSeconds = goals.dailySeconds {
            let remaining = max(0, targetSeconds - todaySeconds)
            let isComplete = todaySeconds >= targetSeconds
            items.append(ReadingGoalMetric(
                kind: .daily,
                label: bookDockText("今日"),
                heroTitle: bookDockText("今日阅读"),
                currentSeconds: todaySeconds,
                currentBooks: nil,
                currentText: formatArchiveDuration(todaySeconds),
                targetText: formatArchiveDuration(targetSeconds),
                remainingText: isComplete
                    ? bookDockText("已达标")
                    : bookDockText("还差 \(formatArchiveDuration(remaining))"),
                ratio: Double(todaySeconds) / Double(targetSeconds),
                hasProgress: todaySeconds > 0,
                isCompleted: isComplete,
                isPending: false
            ))
        }

        if let targetSeconds = goals.weeklySeconds {
            let remaining = max(0, targetSeconds - weekSeconds)
            let isComplete = weekSeconds >= targetSeconds
            items.append(ReadingGoalMetric(
                kind: .weekly,
                label: bookDockText("本周"),
                heroTitle: bookDockText("本周阅读"),
                currentSeconds: weekSeconds,
                currentBooks: nil,
                currentText: formatArchiveDuration(weekSeconds),
                targetText: formatArchiveDuration(targetSeconds),
                remainingText: isComplete
                    ? bookDockText("已达标")
                    : bookDockText("还差 \(formatArchiveDuration(remaining))"),
                ratio: Double(weekSeconds) / Double(targetSeconds),
                hasProgress: weekSeconds > 0,
                isCompleted: isComplete,
                isPending: false
            ))
        }

        if let targetBooks = goals.activeYearlyBooks {
            if let finished = yearlyFinishedBooks {
                let remaining = max(0, targetBooks - finished)
                let isComplete = finished >= targetBooks
                items.append(ReadingGoalMetric(
                    kind: .yearlyBooks,
                    label: bookDockText("年度"),
                    heroTitle: bookDockText("年度完读"),
                    currentSeconds: nil,
                    currentBooks: finished,
                    currentText: "\(finished)",
                    targetText: formatGoalBooksTarget(targetBooks),
                    remainingText: isComplete
                        ? bookDockText("已达成")
                        : formatGoalBooksRemaining(remaining),
                    ratio: Double(finished) / Double(targetBooks),
                    hasProgress: finished > 0,
                    isCompleted: isComplete,
                    isPending: false
                ))
            } else {
                items.append(ReadingGoalMetric(
                    kind: .yearlyBooks,
                    label: bookDockText("年度"),
                    heroTitle: bookDockText("年度完读"),
                    currentSeconds: nil,
                    currentBooks: nil,
                    currentText: "--",
                    targetText: formatGoalBooksTarget(targetBooks),
                    remainingText: bookDockText("加载中..."),
                    ratio: 0,
                    hasProgress: false,
                    isCompleted: false,
                    isPending: true
                ))
            }
        }

        return items
    }
}

private struct GoalCardPressButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed ? 0.985 : 1)
            .opacity(configuration.isPressed ? 0.88 : 1)
            .animation(.easeOut(duration: 0.14), value: configuration.isPressed)
    }
}

private struct ReadingGoalArchShape: Shape {
    let inset: CGFloat

    func path(in rect: CGRect) -> Path {
        let radius = max(0, min(rect.width / 2 - inset, rect.height - inset))
        let center = CGPoint(x: rect.midX, y: rect.maxY - inset)
        var path = Path()
        path.addArc(
            center: center,
            radius: radius,
            startAngle: .degrees(180),
            endAngle: .degrees(360),
            clockwise: false
        )
        return path
    }
}

private struct ReadingGoalArcGauge: View {
    let metric: ReadingGoalMetric

    private let strokeWidth: CGFloat = 8
    private let archWidth: CGFloat = 256
    private let archHeight: CGFloat = 132

    private var accent: Color { ArchiveTheme.chartAccent }

    var body: some View {
        let inset = strokeWidth / 2
        let visibleTrim: CGFloat = metric.isPending ? 0 : max(0.004, metric.clampedRatio)

        ZStack(alignment: .bottom) {
            ReadingGoalArchShape(inset: inset)
                .stroke(
                    accent.opacity(0.13),
                    style: StrokeStyle(lineWidth: strokeWidth, lineCap: .round)
                )

            if !metric.isPending {
                ReadingGoalArchShape(inset: inset)
                    .trim(from: 0, to: visibleTrim)
                    .stroke(
                        accent,
                        style: StrokeStyle(lineWidth: strokeWidth, lineCap: .round)
                    )
                    .animation(.snappy(duration: 0.45), value: visibleTrim)
            }

            VStack(spacing: 4) {
                Text(metric.heroTitle)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.secondary)

                heroReadout

                HStack(spacing: 4) {
                    Text(bookDockText("目标 \(metric.targetText)"))
                        .foregroundStyle(.secondary)

                    if metric.hasProgress, !metric.isPending {
                        Text("·")
                            .foregroundStyle(.quaternary)

                        Text(metric.remainingText)
                            .foregroundStyle(metric.isCompleted ? accent : .secondary)
                            .fontWeight(metric.isCompleted ? .medium : .regular)
                    }

                    Image(systemName: "chevron.right")
                        .font(.system(size: 10, weight: .semibold))
                        .foregroundStyle(.tertiary)
                        .accessibilityHidden(true)
                }
                .font(.footnote.monospacedDigit())
                .lineLimit(1)
                .minimumScaleFactor(0.85)
                .padding(.top, 2)
            }
            .padding(.horizontal, 24)
        }
        .frame(width: archWidth, height: archHeight)
        .frame(maxWidth: .infinity)
    }

    @ViewBuilder
    private var heroReadout: some View {
        if metric.isPending {
            Text("--")
                .font(.system(size: 46, weight: .medium, design: .rounded).monospacedDigit())
                .foregroundStyle(.secondary)
        } else if let seconds = metric.currentSeconds {
            ArchiveDurationHeroText(
                seconds: seconds,
                numberSize: 46,
                unitSize: 16,
                numberWeight: .medium,
                unitWeight: .regular
            )
            .lineLimit(1)
            .minimumScaleFactor(0.75)
            .contentTransition(.numericText())
        } else if let books = metric.currentBooks {
            HStack(alignment: .firstTextBaseline, spacing: 3) {
                Text("\(books)")
                    .font(.system(size: 46, weight: .medium, design: .rounded).monospacedDigit())
                    .foregroundStyle(.primary)
                    .contentTransition(.numericText())
                Text(bookDockText("本"))
                    .font(.system(size: 16, weight: .regular))
                    .foregroundStyle(.secondary)
            }
            .lineLimit(1)
        }
    }
}

private struct ReadingGoalSecondaryStrip: View {
    let metrics: [ReadingGoalMetric]

    private var accent: Color { ArchiveTheme.chartAccent }

    var body: some View {
        if metrics.count == 1, let item = metrics.first {
            singleRow(item)
        } else {
            HStack(alignment: .top, spacing: 16) {
                ForEach(Array(metrics.enumerated()), id: \.element.id) { index, item in
                    if index > 0 {
                        Rectangle()
                            .fill(Color(.separator).opacity(0.45))
                            .frame(width: 1 / UIScreen.main.scale)
                            .padding(.vertical, 2)
                    }
                    compactColumn(item)
                }
            }
        }
    }

    private func singleRow(_ item: ReadingGoalMetric) -> some View {
        VStack(alignment: .leading, spacing: 7) {
            HStack(alignment: .firstTextBaseline, spacing: 6) {
                Text(item.label)
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(.primary)

                if item.hasProgress, !item.isPending {
                    Text(item.remainingText)
                        .font(.caption)
                        .foregroundStyle(item.isCompleted ? accent : Color(.tertiaryLabel))
                        .lineLimit(1)
                }

                Spacer(minLength: 8)

                HStack(alignment: .firstTextBaseline, spacing: 2) {
                    Text(item.currentText)
                        .font(.footnote.weight(.medium).monospacedDigit())
                        .foregroundStyle(item.isPending ? .secondary : .primary)
                    Text("/ \(item.targetText)")
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                }
                .lineLimit(1)
            }

            progressBar(item, height: 5)
        }
    }

    private func compactColumn(_ item: ReadingGoalMetric) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(alignment: .firstTextBaseline, spacing: 4) {
                Text(item.label)
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(.primary)

                Spacer(minLength: 4)

                HStack(alignment: .firstTextBaseline, spacing: 2) {
                    Text(item.currentText)
                        .font(.footnote.weight(.medium).monospacedDigit())
                        .foregroundStyle(item.isCompleted ? accent : (item.isPending ? .secondary : .primary))
                    Text("/ \(item.targetText)")
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                }
                .lineLimit(1)
                .minimumScaleFactor(0.8)
            }

            progressBar(item, height: 4.5)
        }
        .frame(maxWidth: .infinity)
    }

    private func progressBar(_ item: ReadingGoalMetric, height: CGFloat) -> some View {
        GeometryReader { geo in
            ZStack(alignment: .leading) {
                Capsule()
                    .fill(accent.opacity(0.13))
                if !item.isPending {
                    Capsule()
                        .fill(item.clampedRatio > 0 ? accent : accent.opacity(0.5))
                        .frame(width: item.clampedRatio > 0 ? max(height, geo.size.width * item.clampedRatio) : height)
                        .animation(.snappy(duration: 0.45), value: item.clampedRatio)
                }
            }
        }
        .frame(height: height)
    }
}

struct ArchiveGoalsCard: View {
    let snapshot: ReadingGoalSnapshot
    var isLoading = false
    let onTapSettings: () -> Void
    @Environment(\.colorScheme) private var colorScheme

    private var metrics: [ReadingGoalMetric] { snapshot.activeMetrics }

    private var accessibilitySummary: String {
        if metrics.isEmpty {
            return bookDockText("设定阅读目标，每日时长、每周时长或年度本数")
        }
        return metrics.map { metric in
            bookDockText("\(metric.label)目标，已完成 \(metric.currentText)，目标 \(metric.targetText)，\(metric.remainingText)")
        }.joined(separator: "；")
    }

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
        let tintGradient = LinearGradient(
            colors: [
                ArchiveTheme.chartAccent.opacity(colorScheme == .dark ? 0.14 : 0.075),
                ArchiveTheme.chartAccent.opacity(colorScheme == .dark ? 0.04 : 0.015),
            ],
            startPoint: .top,
            endPoint: .bottom
        )

        VStack(alignment: .leading, spacing: 12) {
            Text(bookDockText("阅读目标"))
                .font(.title3.bold())
                .foregroundStyle(.primary)

            Button(action: onTapSettings) {
                Group {
                    if let primary = metrics.first {
                        let secondary = Array(metrics.dropFirst())
                        VStack(spacing: 16) {
                            ReadingGoalArcGauge(metric: primary)

                            if !secondary.isEmpty {
                                Divider()
                                    .opacity(0.5)
                                ReadingGoalSecondaryStrip(metrics: secondary)
                            }
                        }
                        .padding(.horizontal, 16)
                        .padding(.top, 18)
                        .padding(.bottom, 16)
                    } else {
                        emptyStateLayout
                            .padding(.horizontal, 16)
                            .padding(.top, 18)
                            .padding(.bottom, 16)
                    }
                }
                .frame(maxWidth: .infinity)
                .background(Color(.secondarySystemGroupedBackground), in: shape)
                .background(tintGradient, in: shape)
                .overlay(
                    shape.strokeBorder(
                        ArchiveTheme.chartAccent.opacity(colorScheme == .dark ? 0.22 : 0.16),
                        lineWidth: 0.75
                    )
                )
                .contentShape(shape)
                .skeletonPlaceholder(active: isLoading && !metrics.isEmpty)
            }
            .buttonStyle(GoalCardPressButtonStyle())
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(accessibilitySummary)
            .accessibilityHint(bookDockText("轻点设置阅读目标"))
        }
    }

    private var emptyStateLayout: some View {
        let inset: CGFloat = 4
        return ZStack(alignment: .bottom) {
            ReadingGoalArchShape(inset: inset)
                .stroke(
                    ArchiveTheme.chartAccent.opacity(0.26),
                    style: StrokeStyle(lineWidth: 6, lineCap: .round, dash: [6, 8])
                )

            VStack(spacing: 5) {
                Text(bookDockText("设定阅读目标"))
                    .font(.body.weight(.semibold))
                    .foregroundStyle(.primary)

                Text(bookDockText("每日时长 · 每周时长 · 年度本数"))
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.85)

                HStack(spacing: 3) {
                    Text(bookDockText("开始设置"))
                    Image(systemName: "chevron.right")
                        .font(.system(size: 10, weight: .semibold))
                        .accessibilityHidden(true)
                }
                .font(.footnote.weight(.medium))
                .foregroundStyle(ArchiveTheme.chartAccent)
                .padding(.top, 3)
            }
            .padding(.horizontal, 20)
        }
        .frame(width: 240, height: 118)
        .frame(maxWidth: .infinity)
    }
}

private struct GoalDurationWheelPicker: UIViewRepresentable {
    @Binding var minutes: Int
    let maxHours: Int
    let minuteStep: Int
    let minMinutes: Int

    private var minuteValues: [Int] {
        Array(stride(from: 0, to: 60, by: minuteStep))
    }

    func makeCoordinator() -> Coordinator {
        Coordinator(
            minutes: $minutes,
            maxHours: maxHours,
            minuteValues: minuteValues,
            minMinutes: minMinutes
        )
    }

    func makeUIView(context: Context) -> UIPickerView {
        let picker = UIPickerView()
        picker.dataSource = context.coordinator
        picker.delegate = context.coordinator
        syncSelection(on: picker, animated: false)
        return picker
    }

    func updateUIView(_ picker: UIPickerView, context: Context) {
        context.coordinator.minutes = $minutes
        syncSelection(on: picker, animated: true)
    }

    private func syncSelection(on picker: UIPickerView, animated: Bool) {
        let maxMinutes = maxHours * 60
        let clamped = min(max(minutes, minMinutes), maxMinutes)
        let targetHour = clamped / 60
        let targetMinute = targetHour == maxHours ? 0 : clamped % 60
        let minuteRow = nearestMinuteRow(for: targetMinute)
        if picker.selectedRow(inComponent: 0) != targetHour {
            picker.selectRow(targetHour, inComponent: 0, animated: animated)
        }
        if picker.selectedRow(inComponent: 1) != minuteRow {
            picker.selectRow(minuteRow, inComponent: 1, animated: animated)
        }
    }

    private func nearestMinuteRow(for minute: Int) -> Int {
        var bestIndex = 0
        var bestDistance = Int.max
        for (index, value) in minuteValues.enumerated() {
            let distance = abs(value - minute)
            if distance < bestDistance {
                bestDistance = distance
                bestIndex = index
            }
        }
        return bestIndex
    }

    final class Coordinator: NSObject, UIPickerViewDataSource, UIPickerViewDelegate {
        var minutes: Binding<Int>
        let maxHours: Int
        let minuteValues: [Int]
        let minMinutes: Int

        init(minutes: Binding<Int>, maxHours: Int, minuteValues: [Int], minMinutes: Int) {
            self.minutes = minutes
            self.maxHours = maxHours
            self.minuteValues = minuteValues
            self.minMinutes = minMinutes
        }

        func numberOfComponents(in pickerView: UIPickerView) -> Int { 2 }

        func pickerView(_ pickerView: UIPickerView, numberOfRowsInComponent component: Int) -> Int {
            component == 0 ? (maxHours + 1) : minuteValues.count
        }

        func pickerView(_ pickerView: UIPickerView, widthForComponent component: Int) -> CGFloat {
            max(110, (pickerView.bounds.width - 32) / 2)
        }

        func pickerView(_ pickerView: UIPickerView, titleForRow row: Int, forComponent component: Int) -> String? {
            if component == 0 {
                return "\(row) \(bookDockText("小时"))"
            }
            return "\(minuteValues[row]) \(bookDockText("分钟"))"
        }

        func pickerView(_ pickerView: UIPickerView, didSelectRow row: Int, inComponent component: Int) {
            let selectedHour = pickerView.selectedRow(inComponent: 0)
            let selectedMinuteRow = pickerView.selectedRow(inComponent: 1)
            let selectedMinute = minuteValues[min(max(selectedMinuteRow, 0), minuteValues.count - 1)]

            if selectedHour == maxHours && selectedMinute != 0 {
                pickerView.selectRow(0, inComponent: 1, animated: true)
                minutes.wrappedValue = maxHours * 60
                return
            }

            let total = selectedHour * 60 + selectedMinute
            if total < minMinutes {
                let minRow = minuteValues.firstIndex(where: { $0 >= minMinutes }) ?? (minuteValues.count - 1)
                pickerView.selectRow(minRow, inComponent: 1, animated: true)
                minutes.wrappedValue = minuteValues[minRow]
                return
            }

            minutes.wrappedValue = total
        }
    }
}

private struct GoalBooksWheelPicker: UIViewRepresentable {
    @Binding var books: Int
    let range: ClosedRange<Int>

    func makeCoordinator() -> Coordinator {
        Coordinator(books: $books, range: range)
    }

    func makeUIView(context: Context) -> UIPickerView {
        let picker = UIPickerView()
        picker.dataSource = context.coordinator
        picker.delegate = context.coordinator
        syncSelection(on: picker, animated: false)
        return picker
    }

    func updateUIView(_ picker: UIPickerView, context: Context) {
        context.coordinator.books = $books
        syncSelection(on: picker, animated: true)
    }

    private func syncSelection(on picker: UIPickerView, animated: Bool) {
        let clamped = min(max(books, range.lowerBound), range.upperBound)
        let row = clamped - range.lowerBound
        if picker.selectedRow(inComponent: 0) != row {
            picker.selectRow(row, inComponent: 0, animated: animated)
        }
    }

    final class Coordinator: NSObject, UIPickerViewDataSource, UIPickerViewDelegate {
        var books: Binding<Int>
        let range: ClosedRange<Int>

        init(books: Binding<Int>, range: ClosedRange<Int>) {
            self.books = books
            self.range = range
        }

        func numberOfComponents(in pickerView: UIPickerView) -> Int { 1 }

        func pickerView(_ pickerView: UIPickerView, numberOfRowsInComponent component: Int) -> Int {
            range.count
        }

        func pickerView(_ pickerView: UIPickerView, titleForRow row: Int, forComponent component: Int) -> String? {
            formatGoalBooksTarget(range.lowerBound + row)
        }

        func pickerView(_ pickerView: UIPickerView, didSelectRow row: Int, inComponent component: Int) {
            books.wrappedValue = range.lowerBound + row
        }
    }
}

private enum ReadingGoalKind: String, Identifiable {
    case daily, weekly, yearly

    var id: String { rawValue }

    var title: String {
        switch self {
        case .daily: bookDockText("每日阅读时长")
        case .weekly: bookDockText("每周阅读时长")
        case .yearly: bookDockText("年度读完本数")
        }
    }

    var systemImage: String {
        switch self {
        case .daily: "sun.max"
        case .weekly: "calendar"
        case .yearly: "books.vertical"
        }
    }

    static let dailyRange = 5...(6 * 60)
    static let weeklyRange = 30...(42 * 60)
    static let yearlyRange = 1...365
}

struct ReadingGoalsSettingsSheet: View {
    @Bindable var model: AppModel
    @Environment(\.dismiss) private var dismiss

    @State private var dailyEnabled = false
    @State private var dailyMinutes = 30
    @State private var weeklyEnabled = false
    @State private var weeklyMinutes = 180
    @State private var yearlyEnabled = false
    @State private var yearlyBooks = 12
    @State private var didLoad = false
    @State private var expandedGoal: ReadingGoalKind?

    var body: some View {
        NavigationStack {
            List {
                dailySection
                weeklySection
                yearlySection
            }
            .listStyle(.insetGrouped)
            .navigationTitle(bookDockText("阅读目标"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) {
                        dismiss()
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("完成")) {
                        save()
                        dismiss()
                    }
                    .fontWeight(.semibold)
                }
            }
            .onAppear {
                guard !didLoad else { return }
                didLoad = true
                let goals = model.appPreferences.readingGoals
                dailyEnabled = goals.dailySeconds != nil
                dailyMinutes = snapMinutes(goals.dailyMinutes ?? 30, step: 5, range: ReadingGoalKind.dailyRange)
                weeklyEnabled = goals.weeklySeconds != nil
                if let savedWeeklyMinutes = goals.weeklyMinutes {
                    weeklyMinutes = snapMinutes(savedWeeklyMinutes, step: 15, range: ReadingGoalKind.weeklyRange)
                }
                yearlyEnabled = goals.activeYearlyBooks != nil
                if let savedYearlyBooks = goals.activeYearlyBooks {
                    yearlyBooks = min(max(savedYearlyBooks, ReadingGoalKind.yearlyRange.lowerBound), ReadingGoalKind.yearlyRange.upperBound)
                }
            }
        }
    }

    private var dailySection: some View {
        Section {
            goalToggleRow(.daily, isOn: $dailyEnabled)
            if dailyEnabled {
                goalValueRow(.daily, value: formatArchiveDuration(dailyMinutes * 60))
                if expandedGoal == .daily {
                    GoalDurationWheelPicker(
                        minutes: $dailyMinutes,
                        maxHours: 6,
                        minuteStep: 5,
                        minMinutes: 5
                    )
                    .frame(height: 172)
                    .listRowInsets(EdgeInsets(top: 0, leading: 12, bottom: 0, trailing: 12))
                }
            }
        }
    }

    private var weeklySection: some View {
        Section {
            goalToggleRow(.weekly, isOn: $weeklyEnabled)
            if weeklyEnabled {
                goalValueRow(.weekly, value: formatArchiveDuration(weeklyMinutes * 60))
                if expandedGoal == .weekly {
                    GoalDurationWheelPicker(
                        minutes: $weeklyMinutes,
                        maxHours: 42,
                        minuteStep: 15,
                        minMinutes: 30
                    )
                    .frame(height: 172)
                    .listRowInsets(EdgeInsets(top: 0, leading: 12, bottom: 0, trailing: 12))
                }
            }
        }
    }

    private var yearlySection: some View {
        Section {
            goalToggleRow(.yearly, isOn: $yearlyEnabled)
            if yearlyEnabled {
                goalValueRow(.yearly, value: formatGoalBooksTarget(yearlyBooks))
                if expandedGoal == .yearly {
                    GoalBooksWheelPicker(
                        books: $yearlyBooks,
                        range: ReadingGoalKind.yearlyRange
                    )
                    .frame(height: 172)
                    .listRowInsets(EdgeInsets(top: 0, leading: 12, bottom: 0, trailing: 12))
                }
            }
        } footer: {
            Text(bookDockText("按完读记录统计，重读或移除书籍不影响计数。"))
        }
    }

    private func goalToggleRow(_ goal: ReadingGoalKind, isOn: Binding<Bool>) -> some View {
        Toggle(isOn: Binding(
            get: { isOn.wrappedValue },
            set: { enabled in
                withAnimation(.snappy(duration: 0.25)) {
                    isOn.wrappedValue = enabled
                    if enabled {
                        expandedGoal = goal
                    } else if expandedGoal == goal {
                        expandedGoal = nil
                    }
                }
            }
        )) {
            Label {
                Text(goal.title)
                    .foregroundStyle(.primary)
            } icon: {
                Image(systemName: goal.systemImage)
                    .foregroundStyle(.secondary)
            }
        }
        .tint(nil as Color?)
    }

    private func goalValueRow(_ goal: ReadingGoalKind, value: String) -> some View {
        let isExpanded = expandedGoal == goal
        return Button {
            withAnimation(.snappy(duration: 0.25)) {
                expandedGoal = isExpanded ? nil : goal
            }
        } label: {
            LabeledContent(bookDockText("目标")) {
                Text(value)
                    .font(.subheadline.monospacedDigit())
                    .fontWeight(isExpanded ? .semibold : .medium)
                    .foregroundStyle(isExpanded ? ArchiveTheme.chartAccent : .primary)
                    .padding(.horizontal, 11)
                    .padding(.vertical, 5)
                    .background(
                        isExpanded ? ArchiveTheme.chartAccent.opacity(0.14) : Color(.tertiarySystemFill),
                        in: RoundedRectangle(cornerRadius: 8, style: .continuous)
                    )
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityHint(bookDockText(isExpanded ? "轻点收起选择器" : "轻点调整目标数值"))
    }

    private func snapMinutes(_ value: Int, step: Int, range: ClosedRange<Int>) -> Int {
        let clamped = min(max(value, range.lowerBound), range.upperBound)
        let rounded = Int((Double(clamped) / Double(step)).rounded()) * step
        return min(max(rounded, range.lowerBound), range.upperBound)
    }

    private func save() {
        let updated = ReadingGoalsConfig(
            dailyMinutes: dailyEnabled ? dailyMinutes : nil,
            weeklyMinutes: weeklyEnabled ? weeklyMinutes : nil,
            yearlyBooks: yearlyEnabled ? yearlyBooks : nil
        )
        let yearlyTurnedOn = updated.activeYearlyBooks != nil && model.appPreferences.readingGoals.activeYearlyBooks == nil
        model.appPreferences.readingGoals = updated
        if updated.hasAny {
            model.appPreferences.hiddenArchiveModules.remove(.goals)
        }
        if yearlyTurnedOn {
            Task { await model.refreshYearFinishedBooks() }
        }
    }
}

#if DEBUG
#Preview("阅读目标 · 空态") {
    ScrollView {
        ArchiveGoalsCard(
            snapshot: ReadingGoalSnapshot(
                todaySeconds: 0,
                weekSeconds: 0,
                yearlyFinishedBooks: nil,
                currentStreak: 0,
                goals: ReadingGoalsConfig(),
                updatedAt: .now
            ),
            onTapSettings: {}
        )
        .padding(20)
    }
    .background(Color(.systemGroupedBackground))
}

#Preview("阅读目标 · 三目标") {
    ScrollView {
        ArchiveGoalsCard(
            snapshot: ReadingGoalSnapshot(
                todaySeconds: 2_700,
                weekSeconds: 12_600,
                yearlyFinishedBooks: 8,
                currentStreak: 6,
                goals: ReadingGoalsConfig(dailyMinutes: 30, weeklyMinutes: 240, yearlyBooks: 24),
                updatedAt: .now
            ),
            onTapSettings: {}
        )
        .padding(20)
    }
    .background(Color(.systemGroupedBackground))
}

#Preview("阅读目标 · 双目标") {
    ScrollView {
        ArchiveGoalsCard(
            snapshot: ReadingGoalSnapshot(
                todaySeconds: 1_500,
                weekSeconds: 12_600,
                yearlyFinishedBooks: 8,
                currentStreak: 4,
                goals: ReadingGoalsConfig(dailyMinutes: 90, weeklyMinutes: nil, yearlyBooks: 24),
                updatedAt: .now
            ),
            onTapSettings: {}
        )
        .padding(20)
    }
    .background(Color(.systemGroupedBackground))
}

#Preview("阅读目标 · 单目标") {
    ScrollView {
        ArchiveGoalsCard(
            snapshot: ReadingGoalSnapshot(
                todaySeconds: 1_200,
                weekSeconds: 9_000,
                yearlyFinishedBooks: 0,
                currentStreak: 3,
                goals: ReadingGoalsConfig(dailyMinutes: 30, weeklyMinutes: nil, yearlyBooks: nil),
                updatedAt: .now
            ),
            onTapSettings: {}
        )
        .padding(20)
    }
    .background(Color(.systemGroupedBackground))
}

#Preview("阅读目标 · 年度单目标") {
    ScrollView {
        ArchiveGoalsCard(
            snapshot: ReadingGoalSnapshot(
                todaySeconds: 0,
                weekSeconds: 0,
                yearlyFinishedBooks: 8,
                currentStreak: 0,
                goals: ReadingGoalsConfig(dailyMinutes: nil, weeklyMinutes: nil, yearlyBooks: 24),
                updatedAt: .now
            ),
            onTapSettings: {}
        )
        .padding(20)
    }
    .background(Color(.systemGroupedBackground))
}

#Preview("阅读目标 · 年度加载中") {
    ScrollView {
        ArchiveGoalsCard(
            snapshot: ReadingGoalSnapshot(
                todaySeconds: 1_200,
                weekSeconds: 9_000,
                yearlyFinishedBooks: nil,
                currentStreak: 3,
                goals: ReadingGoalsConfig(dailyMinutes: 30, weeklyMinutes: 240, yearlyBooks: 24),
                updatedAt: .now
            ),
            onTapSettings: {}
        )
        .padding(20)
    }
    .background(Color(.systemGroupedBackground))
}

#Preview("阅读目标 · 设置") {
    ReadingGoalsSettingsSheet(model: .preview())
}
#endif
