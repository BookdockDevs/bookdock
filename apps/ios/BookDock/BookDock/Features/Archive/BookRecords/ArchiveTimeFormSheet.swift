import SwiftUI

@MainActor
enum ArchiveChapterProgressCache {
    private static var cache: [String: [ArchiveChapter]] = [:]

    static func cached(for content: ReadingContent) -> [ArchiveChapter]? {
        cache[content.bookKey]
    }

    static func store(_ chapters: [ArchiveChapter], for content: ReadingContent) {
        cache[content.bookKey] = chapters
    }

    static func load(for content: ReadingContent, server: BookDockServer?) async -> [ArchiveChapter] {
        if let existing = cache[content.bookKey] {
            return existing
        }
        let loaded: [ArchiveChapter]
        switch content {
        case let .device(bookID, _):
            loaded = await Task.detached(priority: .userInitiated) {
                guard let book = try? DeviceLibrary.book(bookID) else { return [ArchiveChapter]() }
                return (try? LocalPublicationReader.archiveChapters(for: book)) ?? []
            }.value
        case let .server(_, _, bookVersionID, _):
            guard let server else { return [] }
            loaded = (try? await server.archiveChapters(bookID: bookVersionID)) ?? []
        }
        if !Task.isCancelled {
            cache[content.bookKey] = loaded
        }
        return loaded
    }
}

struct ArchiveTimeFormSheet: View {
    private enum ProgressInputMode: String, CaseIterable, Identifiable {
        case percent
        case chapter

        var id: String { rawValue }
    }

    private enum ChapterPickerField: Identifiable {
        case start
        case end

        var id: Int { self == .start ? 0 : 1 }
    }

    private enum Mode {
        case archiveCreate(server: BookDockServer?, content: ReadingContent, initialStartFraction: Double?, onSaved: () async -> Void)
        case archiveEdit(server: BookDockServer?, content: ReadingContent, editing: ReaderTime, onSaved: () async -> Void)
        case manualConfirm(session: ReaderTime, onSave: (ReaderTime) -> Void, onDiscard: () -> Void)
    }

    private static let progressModeDefaultsKey = "bookdock.archive.manualProgressMode"
    private static let recordStartTimeDefaultsKey = "bookdock.archive.manualRecordStartTime"

    private struct ManualBaseline {
        let dateStr: String
        let hours: Int
        let minutes: Int
        let recordStartTime: Bool
        let startHourMinute: String
        let startPercentText: String
        let endPercentText: String
    }

    private let mode: Mode
    private let manualBaseline: ManualBaseline?

    @Environment(\.dismiss) private var dismiss
    @State private var dateValue: Date
    @State private var hours: Int
    @State private var minutes: Int
    @State private var recordStartTime: Bool
    @State private var startPercentText: String
    @State private var endPercentText: String
    @State private var progressInputMode: ProgressInputMode
    @State private var chapterRanges: [ChapterProgressRange]?
    @State private var startChapterIndex: Int?
    @State private var endChapterIndex: Int?
    @State private var activeChapterPicker: ChapterPickerField?
    @State private var markFinished = false
    @State private var conflictingIDs: [String] = []
    @State private var replaceOverlaps = false
    @State private var submission: (fingerprint: String, requestID: String)?
    @State private var saving = false
    @State private var errorMessage: String?

    private let presets = [15, 30, 60, 120]

    init(
        model: AppModel,
        content: ReadingContent,
        editing: ReaderTime?,
        initialChapters: [ArchiveChapter]? = nil,
        onSaved: @escaping () async -> Void
    ) {
        self.init(
            server: model.server,
            content: content,
            editing: editing,
            initialChapters: initialChapters,
            onSaved: onSaved
        )
    }

    init(
        server: BookDockServer?,
        content: ReadingContent,
        editing: ReaderTime?,
        initialStartFraction: Double? = nil,
        initialChapters: [ArchiveChapter]? = nil,
        onSaved: @escaping () async -> Void
    ) {
        if let editing {
            self.mode = .archiveEdit(server: server, content: content, editing: editing, onSaved: onSaved)
        } else {
            self.mode = .archiveCreate(server: server, content: content, initialStartFraction: initialStartFraction, onSaved: onSaved)
        }
        self.manualBaseline = nil

        let initialDate: Date = {
            if let ms = editing?.startedAt {
                return Date(timeIntervalSince1970: TimeInterval(ms) / 1000)
            }
            if let editing, let parsed = Self.parseDate(editing.date) {
                return parsed
            }
            return .now
        }()
        let totalMins = editing.map { max(1, Int((Double($0.durationSeconds) / 60.0).rounded())) } ?? 30
        let initialHours = min(24, totalMins / 60)
        let initialMinutes = initialHours == 24 ? 0 : totalMins % 60
        let hasStart: Bool = if let editing {
            editing.startedAt != nil
        } else {
            UserDefaults.standard.bool(forKey: Self.recordStartTimeDefaultsKey)
        }
        let seedChapters = initialChapters ?? ArchiveChapterProgressCache.cached(for: content)
        let savedModeRaw = UserDefaults.standard.string(forKey: Self.progressModeDefaultsKey)
        let initialMode: ProgressInputMode = (editing == nil && savedModeRaw == ProgressInputMode.chapter.rawValue) ? .chapter : .percent

        _dateValue = State(initialValue: initialDate)
        _hours = State(initialValue: initialHours)
        _minutes = State(initialValue: initialMinutes)
        _recordStartTime = State(initialValue: hasStart)
        _startPercentText = State(initialValue: Self.formatPercent(editing?.startFraction ?? initialStartFraction))
        _endPercentText = State(initialValue: Self.formatPercent(editing?.endFraction))
        _progressInputMode = State(initialValue: initialMode)
        _chapterRanges = State(initialValue: seedChapters.flatMap(ChapterProgressRange.build(from:)))
    }

    init(manualSession: ReaderTime, onSave: @escaping (ReaderTime) -> Void, onDiscard: @escaping () -> Void) {
        self.mode = .manualConfirm(session: manualSession, onSave: onSave, onDiscard: onDiscard)

        let initialDate: Date = {
            if let ms = manualSession.startedAt {
                return Date(timeIntervalSince1970: TimeInterval(ms) / 1000)
            }
            return Self.parseDate(manualSession.date) ?? .now
        }()
        let totalMins = max(1, Int((Double(manualSession.durationSeconds) / 60.0).rounded()))
        let initialHours = min(24, totalMins / 60)
        let initialMinutes = initialHours == 24 ? 0 : totalMins % 60
        let hasStart = manualSession.startedAt != nil
        let initialStartPct = Self.formatPercent(manualSession.startFraction)
        let initialEndPct = Self.formatPercent(manualSession.endFraction)

        self.manualBaseline = ManualBaseline(
            dateStr: Self.formatDate(initialDate, in: .current),
            hours: initialHours,
            minutes: initialMinutes,
            recordStartTime: hasStart,
            startHourMinute: Self.formatHourMinute(initialDate, in: .current),
            startPercentText: initialStartPct,
            endPercentText: initialEndPct
        )

        _dateValue = State(initialValue: initialDate)
        _hours = State(initialValue: initialHours)
        _minutes = State(initialValue: initialMinutes)
        _recordStartTime = State(initialValue: hasStart)
        _startPercentText = State(initialValue: initialStartPct)
        _endPercentText = State(initialValue: initialEndPct)
        _progressInputMode = State(initialValue: .percent)
        _chapterRanges = State(initialValue: nil)
    }

    private var totalSeconds: Int {
        hours * 3600 + minutes * 60
    }

    private var isValidDuration: Bool {
        (60...86_400).contains(totalSeconds)
    }

    private var isManualConfirm: Bool {
        if case .manualConfirm = mode { return true }
        return false
    }

    private var isArchiveCreate: Bool {
        if case .archiveCreate = mode { return true }
        return false
    }

    private var canUseChapterMode: Bool {
        guard let chapterRanges else { return false }
        return !chapterRanges.isEmpty
    }

    private var effectiveProgressMode: ProgressInputMode {
        canUseChapterMode ? progressInputMode : .percent
    }

    private var chapterLoadContext: (server: BookDockServer?, content: ReadingContent)? {
        switch mode {
        case let .archiveCreate(server, content, _, _), let .archiveEdit(server, content, _, _):
            return (server, content)
        case .manualConfirm:
            return nil
        }
    }

    private var initialCreateStartFraction: Double? {
        if case let .archiveCreate(_, _, initialStartFraction, _) = mode {
            return initialStartFraction
        }
        return nil
    }

    private var isUntouchedManual: Bool {
        guard let manualBaseline else { return false }
        let sameDate = Self.formatDate(dateValue, in: .current) == manualBaseline.dateStr
        let sameDuration = hours == manualBaseline.hours && minutes == manualBaseline.minutes
        let sameStartToggle = recordStartTime == manualBaseline.recordStartTime
        let sameStartTime = !recordStartTime || Self.formatHourMinute(dateValue, in: .current) == manualBaseline.startHourMinute
        let sameProgress = startPercentText.trimmingCharacters(in: .whitespacesAndNewlines) == manualBaseline.startPercentText
            && endPercentText.trimmingCharacters(in: .whitespacesAndNewlines) == manualBaseline.endPercentText
        return sameDate && sameDuration && sameStartToggle && sameStartTime && sameProgress
    }

    private var canSave: Bool {
        isUntouchedManual || isValidDuration
    }

    private var sheetTitle: String {
        switch mode {
        case .archiveCreate: return bookDockText("补录阅读时长")
        case .archiveEdit: return bookDockText("编辑阅读时长")
        case .manualConfirm: return bookDockText("保存本次阅读")
        }
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    VStack(spacing: 4) {
                        HStack(spacing: 8) {
                            ForEach(presets, id: \.self) { preset in
                                let selected = (hours * 60 + minutes) == preset
                                Button {
                                    hours = preset / 60
                                    minutes = preset % 60
                                } label: {
                                    Text(preset < 60 ? bookDockText("\(preset)分") : bookDockText("\(preset / 60)小时"))
                                        .font(.subheadline.weight(.medium))
                                        .frame(maxWidth: .infinity)
                                        .padding(.vertical, 8)
                                        .background(
                                            selected
                                                ? Color.primary
                                                : Color(.tertiarySystemFill),
                                            in: Capsule()
                                        )
                                        .foregroundStyle(selected ? Color(.systemBackground) : .primary)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.top, 2)

                        DurationWheelPicker(hours: $hours, minutes: $minutes)
                            .frame(height: 150)
                            .onChange(of: hours) { _, newHours in
                                if newHours == 24 { minutes = 0 }
                            }
                            .onChange(of: minutes) { _, newMinutes in
                                if hours == 24 && newMinutes != 0 { minutes = 0 }
                            }
                    }
                } header: {
                    Text(bookDockText("阅读时长"))
                }

                Section {
                    Toggle(bookDockText("记录开始时间"), isOn: $recordStartTime.animation(.easeInOut(duration: 0.2)))
                        .tint(nil as Color?)
                    DatePicker(
                        bookDockText("日期"),
                        selection: $dateValue,
                        displayedComponents: .date
                    )
                    if recordStartTime {
                        DatePicker(
                            bookDockText("开始时间"),
                            selection: $dateValue,
                            displayedComponents: .hourAndMinute
                        )
                        .environment(\.locale, Self.twentyFourHourLocale)
                    }
                }

                Section {
                    if effectiveProgressMode == .percent {
                        HStack(spacing: 12) {
                            HStack(spacing: 8) {
                                Text(bookDockText("起始"))
                                    .font(.body)
                                    .foregroundStyle(.primary)
                                Spacer(minLength: 4)
                                HStack(spacing: 3) {
                                    TextField("—", text: $startPercentText)
                                        .keyboardType(.decimalPad)
                                        .multilineTextAlignment(.trailing)
                                        .monospacedDigit()
                                        .frame(width: 40)
                                    Text("%")
                                        .font(.subheadline)
                                        .foregroundStyle(.secondary)
                                        .fixedSize()
                                }
                                .padding(.horizontal, 10)
                                .padding(.vertical, 6)
                                .background(Color(.tertiarySystemFill), in: Capsule())
                            }

                            HStack(spacing: 8) {
                                Text(bookDockText("结束"))
                                    .font(.body)
                                    .foregroundStyle(.primary)
                                Spacer(minLength: 4)
                                HStack(spacing: 3) {
                                    TextField("—", text: $endPercentText)
                                        .keyboardType(.decimalPad)
                                        .multilineTextAlignment(.trailing)
                                        .monospacedDigit()
                                        .frame(width: 40)
                                    Text("%")
                                        .font(.subheadline)
                                        .foregroundStyle(.secondary)
                                        .fixedSize()
                                }
                                .padding(.horizontal, 10)
                                .padding(.vertical, 6)
                                .background(Color(.tertiarySystemFill), in: Capsule())
                            }
                        }
                    } else {
                        let startTitle = startChapterIndex.flatMap { idx in
                            chapterRanges.flatMap { $0.indices.contains(idx) ? $0[idx].title : nil }
                        }
                        let endTitle = endChapterIndex.flatMap { idx in
                            chapterRanges.flatMap { $0.indices.contains(idx) ? $0[idx].title : nil }
                        }

                        Button {
                            activeChapterPicker = .start
                        } label: {
                            HStack(spacing: 8) {
                                Text(bookDockText("起始章节"))
                                    .foregroundStyle(.primary)
                                Spacer(minLength: 8)
                                Text(startTitle ?? bookDockText("请选择"))
                                    .font(.subheadline)
                                    .foregroundStyle(startTitle == nil ? .tertiary : .secondary)
                                    .lineLimit(1)
                                Image(systemName: "chevron.down")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.tertiary)
                            }
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)

                        Button {
                            activeChapterPicker = .end
                        } label: {
                            HStack(spacing: 8) {
                                Text(bookDockText("结束章节"))
                                    .foregroundStyle(.primary)
                                Spacer(minLength: 8)
                                Text(endTitle ?? bookDockText("请选择"))
                                    .font(.subheadline)
                                    .foregroundStyle(endTitle == nil ? .tertiary : .secondary)
                                    .lineLimit(1)
                                Image(systemName: "chevron.down")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.tertiary)
                            }
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)

                        if let startPct = Double(startPercentText.trimmingCharacters(in: .whitespacesAndNewlines)),
                           let endPct = Double(endPercentText.trimmingCharacters(in: .whitespacesAndNewlines)),
                           endPct >= startPct {
                            HStack {
                                Text(Self.formatProgressPreviewSummary(startPct: startPct, endPct: endPct))
                                    .font(.caption)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                                Spacer()
                                Button(bookDockText("清除")) {
                                    startChapterIndex = nil
                                    endChapterIndex = nil
                                    startPercentText = ""
                                    endPercentText = ""
                                    clearConflicts()
                                }
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .buttonStyle(.plain)
                            }
                        }
                    }

                    if isArchiveCreate {
                        Toggle(bookDockText("同时标记为已读完"), isOn: $markFinished)
                            .tint(nil as Color?)
                    }
                } header: {
                    HStack {
                        Text(bookDockText("阅读进度"))
                        Spacer()
                        if canUseChapterMode {
                            Picker("", selection: $progressInputMode) {
                                Text(bookDockText("进度")).tag(ProgressInputMode.percent)
                                Text(bookDockText("章节")).tag(ProgressInputMode.chapter)
                            }
                            .pickerStyle(.segmented)
                            .labelsHidden()
                            .frame(width: 112)
                            .textCase(nil)
                        }
                    }
                }

                if !conflictingIDs.isEmpty && isArchiveCreate {
                    Section {
                        Toggle(bookDockText("替换重叠记录"), isOn: $replaceOverlaps)
                            .tint(.orange)
                    } footer: {
                        Text(bookDockText("所选时间段与本书已有记录重叠。开启后将替换重叠记录并保存。"))
                    }
                }

                if let errorMessage {
                    Section {
                        Text(errorMessage)
                            .font(.caption)
                            .foregroundStyle(.red)
                    }
                }
            }
            .navigationTitle(sheetTitle)
            .navigationBarTitleDisplayMode(.inline)
            .onChange(of: dateValue) { _, _ in clearConflicts() }
            .onChange(of: hours) { _, _ in clearConflicts() }
            .onChange(of: minutes) { _, _ in clearConflicts() }
            .onChange(of: recordStartTime) { _, newValue in
                if isArchiveCreate {
                    UserDefaults.standard.set(newValue, forKey: Self.recordStartTimeDefaultsKey)
                }
                clearConflicts()
            }
            .onChange(of: progressInputMode) { _, newMode in
                if isArchiveCreate {
                    UserDefaults.standard.set(newMode.rawValue, forKey: Self.progressModeDefaultsKey)
                }
            }
            .onChange(of: startPercentText) { _, _ in
                if effectiveProgressMode == .percent {
                    startChapterIndex = nil
                    endChapterIndex = nil
                }
                clearConflicts()
            }
            .onChange(of: endPercentText) { _, _ in
                if effectiveProgressMode == .percent {
                    startChapterIndex = nil
                    endChapterIndex = nil
                }
                clearConflicts()
            }
            .task {
                guard chapterRanges == nil, let ctx = chapterLoadContext else { return }
                let loaded = await ArchiveChapterProgressCache.load(for: ctx.content, server: ctx.server)
                chapterRanges = ChapterProgressRange.build(from: loaded)
            }
            .sheet(item: $activeChapterPicker) { field in
                if let ranges = chapterRanges {
                    chapterPickerSheet(field: field, ranges: ranges)
                }
            }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(isManualConfirm ? bookDockText("放弃") : bookDockText("取消"), role: isManualConfirm ? .destructive : nil) {
                        if case let .manualConfirm(_, _, onDiscard) = mode {
                            onDiscard()
                        }
                        dismiss()
                    }
                    .disabled(saving)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("保存")) {
                        Task { await save() }
                    }
                    .fontWeight(.semibold)
                    .tint(.blue)
                    .disabled(saving || !canSave)
                }
            }
        }
        .tint(.primary)
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .presentationBackground(Color(.systemGroupedBackground))
    }

    private func clearConflicts() {
        conflictingIDs = []
        replaceOverlaps = false
    }

    private func save() async {
        saving = true
        errorMessage = nil
        defer { saving = false }

        let zone = TimeZone.current
        let dateStr = Self.formatDate(dateValue, in: zone)
        let startedAtMs: Int? = {
            guard recordStartTime else { return nil }
            var cal = Calendar(identifier: .gregorian)
            cal.timeZone = zone
            let comps = cal.dateComponents([.year, .month, .day, .hour, .minute], from: dateValue)
            var merged = DateComponents()
            merged.year = comps.year
            merged.month = comps.month
            merged.day = comps.day
            merged.hour = comps.hour
            merged.minute = comps.minute
            merged.second = 0
            return cal.date(from: merged).map { Int($0.timeIntervalSince1970 * 1000) }
        }()

        let parsedProgress: (start: Double?, end: Double?)
        do {
            parsedProgress = try parseProgressRange()
        } catch let validationError as ProgressValidationError {
            errorMessage = validationError.message
            return
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
            return
        }

        switch mode {
        case let .manualConfirm(session, onSave, _):
            if isUntouchedManual {
                onSave(session)
            } else {
                let updated = ReaderTime(
                    id: session.id,
                    startedAt: startedAtMs,
                    endedAt: startedAtMs.map { $0 + totalSeconds * 1000 },
                    durationSeconds: totalSeconds,
                    date: dateStr,
                    timezone: zone.identifier,
                    source: session.source ?? "manual",
                    revisionId: session.revisionId,
                    startFraction: parsedProgress.start,
                    endFraction: parsedProgress.end
                )
                onSave(updated)
            }
            dismiss()

        case let .archiveEdit(server, content, editing, onSaved):
            let input = ArchiveTimeInput(
                date: dateStr,
                durationSeconds: totalSeconds,
                startedAt: startedAtMs,
                timezone: zone.identifier,
                replaceSessionIDs: [],
                startFraction: parsedProgress.start,
                endFraction: parsedProgress.end
            )
            do {
                try await ArchiveCommands.editTime(input, original: editing, content: content, server: server)
                dismiss()
                await onSaved()
            } catch {
                if ArchiveCommands.conflictDetails(from: error) != nil {
                    errorMessage = bookDockText("该时间段与已有阅读记录重叠，请调整开始时间或时长。")
                } else {
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
            }

        case let .archiveCreate(server, content, _, onSaved):
            let replaceIDs = replaceOverlaps ? conflictingIDs : []
            let input = ArchiveTimeInput(
                date: dateStr,
                durationSeconds: totalSeconds,
                startedAt: startedAtMs,
                timezone: zone.identifier,
                replaceSessionIDs: replaceIDs,
                startFraction: parsedProgress.start,
                endFraction: parsedProgress.end,
                startChapterIndex: parsedProgress.start != nil ? startChapterIndex : nil,
                endChapterIndex: parsedProgress.end != nil ? endChapterIndex : nil,
                finished: markFinished
            )
            do {
                let startKey = parsedProgress.start.map { String(format: "%.6f", $0) } ?? "nil"
                let endKey = parsedProgress.end.map { String(format: "%.6f", $0) } ?? "nil"
                let startChKey = (parsedProgress.start != nil ? startChapterIndex : nil).map(String.init) ?? "nil"
                let endChKey = (parsedProgress.end != nil ? endChapterIndex : nil).map(String.init) ?? "nil"
                let fingerprint = "\(dateStr)|\(totalSeconds)|\(startedAtMs.map(String.init) ?? "nil")|\(startKey)|\(endKey)|\(startChKey)|\(endChKey)|\(markFinished)|\(replaceIDs.joined(separator: ","))"
                let requestID: String
                if let existing = submission, existing.fingerprint == fingerprint {
                    requestID = existing.requestID
                } else {
                    requestID = UUID().uuidString
                    submission = (fingerprint, requestID)
                }
                _ = try await ArchiveCommands.addTime(input, requestID: requestID, content: content, server: server)
                dismiss()
                await onSaved()
            } catch {
                if let conflict = ArchiveCommands.conflictDetails(from: error) {
                    if conflict.hasUnreplaceableConflicts || conflict.conflictingSessionIds.isEmpty {
                        conflictingIDs = []
                        replaceOverlaps = false
                        errorMessage = bookDockText("该时间段与已有阅读记录重叠，请调整开始时间或时长。")
                    } else {
                        conflictingIDs = conflict.conflictingSessionIds
                        errorMessage = bookDockText("该时间段与已有记录重叠，可勾选下方选项替换后保存。")
                    }
                } else {
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
            }
        }
    }

    @ViewBuilder
    private func chapterPickerSheet(field: ChapterPickerField, ranges: [ChapterProgressRange]) -> some View {
        let scrollTarget: Int? = {
            switch field {
            case .start:
                if let startChapterIndex { return startChapterIndex }
                if let pct = Double(startPercentText.trimmingCharacters(in: .whitespacesAndNewlines)) {
                    return ChapterProgressRange.chapterIndex(at: pct, in: ranges)
                }
                if let initial = initialCreateStartFraction {
                    return ChapterProgressRange.chapterIndex(at: initial * 100.0, in: ranges)
                }
                return nil
            case .end:
                if let endChapterIndex { return endChapterIndex }
                if let startChapterIndex { return startChapterIndex }
                if let pct = Double(endPercentText.trimmingCharacters(in: .whitespacesAndNewlines)) {
                    return ChapterProgressRange.chapterIndex(at: pct, in: ranges)
                }
                return nil
            }
        }()
        let entries = ranges.map { range in
            let pct = field == .start ? range.startPct : range.endPct
            return ChapterPickerEntry(
                index: range.index,
                title: range.title,
                depth: range.depth,
                trailingLabel: "\(Int(pct.rounded()))%"
            )
        }
        let selected: Set<Int> = {
            let idx = field == .start ? startChapterIndex : endChapterIndex
            return idx.map { [$0] } ?? []
        }()

        NavigationStack {
            ChapterPickerList(
                entries: entries,
                selectedIndices: selected,
                mode: .single,
                isDisabled: { idx in
                    field == .end && startChapterIndex != nil && idx < startChapterIndex!
                },
                scrollToIndex: scrollTarget
            ) { picked in
                let nextStart: Int = switch field {
                case .start: picked
                case .end:
                    if let cur = startChapterIndex, cur <= picked { cur } else { picked }
                }
                let nextEnd: Int = switch field {
                case .end: picked
                case .start:
                    if let cur = endChapterIndex, cur >= picked { cur } else { picked }
                }
                if ranges.indices.contains(nextStart), ranges.indices.contains(nextEnd) {
                    let startRange = ranges[nextStart]
                    let endRange = ranges[nextEnd]
                    startChapterIndex = nextStart
                    endChapterIndex = nextEnd
                    startPercentText = Self.formatPercent(startRange.startPct / 100.0)
                    endPercentText = Self.formatPercent(endRange.endPct / 100.0)
                    clearConflicts()
                }
                activeChapterPicker = nil
            }
            .navigationTitle(field == .start ? bookDockText("起始章节") : bookDockText("结束章节"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("关闭")) { activeChapterPicker = nil }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }

    private static func formatProgressPreviewSummary(startPct: Double, endPct: Double) -> String {
        let rawDelta = max(0.0, endPct - startPct)
        let useTwoDecimals = rawDelta > 0.0 && rawDelta < 1.0
        let scale = useTwoDecimals ? 100.0 : 10.0
        let roundedStart = (startPct * scale).rounded() / scale
        let roundedEnd = (endPct * scale).rounded() / scale
        let displayDelta = max(0.0, roundedEnd - roundedStart)
        if useTwoDecimals {
            return String(format: "%.2f%% → %.2f%% (+%.2f%%)", roundedStart, roundedEnd, displayDelta)
        }
        return String(format: "%.1f%% → %.1f%% (+%.1f%%)", roundedStart, roundedEnd, displayDelta)
    }

    private struct ProgressValidationError: Error {
        let message: String
    }

    private func parseProgressRange() throws -> (start: Double?, end: Double?) {
        let rawStart = startPercentText.trimmingCharacters(in: .whitespacesAndNewlines)
        let rawEnd = endPercentText.trimmingCharacters(in: .whitespacesAndNewlines)
        if rawStart.isEmpty && rawEnd.isEmpty { return (nil, nil) }
        guard !rawStart.isEmpty && !rawEnd.isEmpty else {
            throw ProgressValidationError(message: bookDockText("请同时填写起始和结束进度。"))
        }
        guard let startPct = Double(rawStart), let endPct = Double(rawEnd),
              startPct.isFinite, endPct.isFinite,
              (0...100).contains(startPct), (0...100).contains(endPct) else {
            throw ProgressValidationError(message: bookDockText("请输入 0 到 100 之间的进度。"))
        }
        guard endPct >= startPct else {
            throw ProgressValidationError(message: bookDockText("结束进度不能小于起始进度。"))
        }
        return (startPct / 100.0, endPct / 100.0)
    }

    private static func formatPercent(_ fraction: Double?) -> String {
        guard let fraction, fraction.isFinite else { return "" }
        let pct = min(100, max(0, fraction * 100))
        let rounded = (pct * 100).rounded() / 100
        if rounded == rounded.rounded() {
            return String(Int(rounded))
        }
        return String(format: "%.2f", rounded).replacingOccurrences(of: #"0+$"#, with: "", options: .regularExpression)
    }

    private static var twentyFourHourLocale: Locale {
        var components = Locale.Components(locale: .current)
        components.hourCycle = .zeroToTwentyThree
        return Locale(components: components)
    }

    private static func parseDate(_ iso: String) -> Date? {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = .current
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter.date(from: iso)
    }

    private static func formatDate(_ date: Date, in zone: TimeZone) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = zone
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter.string(from: date)
    }

    private static func formatHourMinute(_ date: Date, in zone: TimeZone) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = zone
        formatter.dateFormat = "HH:mm"
        return formatter.string(from: date)
    }
}

private struct DurationWheelPicker: UIViewRepresentable {
    @Binding var hours: Int
    @Binding var minutes: Int

    func makeCoordinator() -> Coordinator {
        Coordinator(hours: $hours, minutes: $minutes)
    }

    func makeUIView(context: Context) -> UIPickerView {
        let picker = UIPickerView()
        picker.dataSource = context.coordinator
        picker.delegate = context.coordinator
        picker.selectRow(min(24, max(0, hours)), inComponent: 0, animated: false)
        picker.selectRow(min(59, max(0, minutes)), inComponent: 1, animated: false)
        return picker
    }

    func updateUIView(_ picker: UIPickerView, context: Context) {
        context.coordinator.hours = $hours
        context.coordinator.minutes = $minutes
        let targetHour = min(24, max(0, hours))
        let targetMinute = targetHour == 24 ? 0 : min(59, max(0, minutes))
        if picker.selectedRow(inComponent: 0) != targetHour {
            picker.selectRow(targetHour, inComponent: 0, animated: true)
        }
        if picker.selectedRow(inComponent: 1) != targetMinute {
            picker.selectRow(targetMinute, inComponent: 1, animated: true)
        }
    }

    final class Coordinator: NSObject, UIPickerViewDataSource, UIPickerViewDelegate {
        var hours: Binding<Int>
        var minutes: Binding<Int>

        init(hours: Binding<Int>, minutes: Binding<Int>) {
            self.hours = hours
            self.minutes = minutes
        }

        func numberOfComponents(in pickerView: UIPickerView) -> Int { 2 }

        func pickerView(_ pickerView: UIPickerView, numberOfRowsInComponent component: Int) -> Int {
            component == 0 ? 25 : 60
        }

        func pickerView(_ pickerView: UIPickerView, widthForComponent component: Int) -> CGFloat {
            max(110, (pickerView.bounds.width - 32) / 2)
        }

        func pickerView(_ pickerView: UIPickerView, titleForRow row: Int, forComponent component: Int) -> String? {
            component == 0 ? "\(row) \(bookDockText("小时"))" : "\(row) \(bookDockText("分钟"))"
        }

        func pickerView(_ pickerView: UIPickerView, didSelectRow row: Int, inComponent component: Int) {
            if component == 0 {
                hours.wrappedValue = row
                if row == 24 && minutes.wrappedValue != 0 {
                    minutes.wrappedValue = 0
                    pickerView.selectRow(0, inComponent: 1, animated: true)
                }
            } else {
                if hours.wrappedValue == 24 && row != 0 {
                    minutes.wrappedValue = 0
                    pickerView.selectRow(0, inComponent: 1, animated: true)
                } else {
                    minutes.wrappedValue = row
                }
            }
        }
    }
}
