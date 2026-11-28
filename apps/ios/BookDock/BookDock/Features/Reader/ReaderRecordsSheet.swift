import SwiftUI

struct ReaderRecordsSheet: View {
    private enum SectionTab: String, CaseIterable, Identifiable {
        case notes
        case stats
        var id: String { rawValue }
    }

    let records: ReaderDeviceRecords
    let revisionID: String
    let fraction: Double?
    let busy: Bool
    var annotationCommands: AnnotationCommands? = nil
    var server: BookDockServer? = nil
    let onJump: (String) -> Void
    let onEditMark: (ReaderMark) -> Void
    let onDeleteMark: (ReaderMark) -> Void
    var onShareMark: ((ReaderMark) -> Void)? = nil

    @Environment(\.dismiss) private var dismiss
    @State private var selectedTab: SectionTab = .notes

    private var progressPercentText: String {
        guard let fraction else { return "—" }
        let percent = min(100, max(0, Int((fraction * 100).rounded())))
        return "\(percent)%"
    }

    private var totalSeconds: Int {
        records.sessions.reduce(0) { $0 + $1.durationSeconds }
    }

    private var readingDays: Int {
        Set(records.sessions.map(\.date)).count
    }

    private var averageDailyText: String {
        guard readingDays > 0 else { return "—" }
        return formatDuration(totalSeconds / readingDays)
    }

    var body: some View {
        NavigationStack {
            Group {
                if selectedTab == .notes {
                    notesView
                } else {
                    statsView
                }
            }
            .disabled(busy)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .principal) {
                    Picker("", selection: $selectedTab) {
                        Text(bookDockText("笔记")).tag(SectionTab.notes)
                        Text(bookDockText("数据")).tag(SectionTab.stats)
                    }
                    .pickerStyle(.segmented)
                    .frame(width: 168)
                }

                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        dismiss()
                    } label: {
                        Label(bookDockText("关闭"), systemImage: "xmark")
                    }
                }
            }
        }
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
    }

    @ViewBuilder
    private var notesView: some View {
        if records.marks.isEmpty {
            ContentUnavailableView(
                bookDockText("还没有笔记"),
                systemImage: "highlighter"
            )
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Color(.systemGroupedBackground))
        } else {
            List {
                Section {
                    ForEach(records.marks) { mark in
                        markRow(mark)
                            .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                                Button(bookDockText("删除"), role: .destructive) {
                                    onDeleteMark(mark)
                                }
                                Button(bookDockText("编辑")) {
                                    onEditMark(mark)
                                }
                                .tint(.accentColor)
                            }
                    }
                }
            }
            .listStyle(.insetGrouped)
            .listSectionSpacing(.compact)
            .contentMargins(.top, 8, for: .scrollContent)
        }
    }

    private var statsView: some View {
        List {
            Section {
                HStack(spacing: 0) {
                    summaryMetric(value: progressPercentText, label: bookDockText("已读进度"))
                    Divider().frame(height: 26)
                    summaryMetric(value: formatDuration(totalSeconds), label: bookDockText("总时长"))
                    Divider().frame(height: 26)
                    summaryMetric(value: "\(records.marks.count)", label: bookDockText("笔记"))
                }
                .padding(.vertical, 6)
            }

            Section {
                HStack(spacing: 0) {
                    summaryMetric(value: "\(readingDays)", label: bookDockText("阅读天数"))
                    Divider().frame(height: 26)
                    summaryMetric(value: averageDailyText, label: bookDockText("平均每天时长"))
                }
                .padding(.vertical, 6)
            }

            Section(bookDockText("阅读明细")) {
                if records.sessions.isEmpty {
                    Text(bookDockText("还没有阅读记录"))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                } else {
                    ForEach(records.sessions) { session in
                        HStack {
                            Text(session.date)
                                .font(.subheadline.monospacedDigit())
                            Spacer()
                            Text(formatDuration(session.durationSeconds))
                                .font(.subheadline.monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .listSectionSpacing(.compact)
        .contentMargins(.top, 8, for: .scrollContent)
    }

    private func markRow(_ mark: ReaderMark) -> some View {
        let cfi = mark.navigation(in: revisionID)
        let hasNote = mark.note?.isEmpty == false

        return HStack(alignment: .top, spacing: 12) {
            Image(systemName: markIcon(mark.type))
                .font(.subheadline)
                .foregroundStyle(markTint(mark.type))
                .frame(width: 20)
                .padding(.top, 2)

            Button {
                guard let cfi else { return }
                dismiss()
                onJump(cfi)
            } label: {
                VStack(alignment: .leading, spacing: 6) {
                    if let note = mark.note, !note.isEmpty {
                        Text(note)
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.primary)
                            .multilineTextAlignment(.leading)
                    }

                    let snippet = mark.text.isEmpty ? (mark.chapter ?? mark.type.label) : mark.text
                    if hasNote {
                        HStack(alignment: .top, spacing: 8) {
                            RoundedRectangle(cornerRadius: 1, style: .continuous)
                                .fill(markTint(mark.type).opacity(0.45))
                                .frame(width: 2)
                            Text(snippet)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .lineLimit(3)
                                .multilineTextAlignment(.leading)
                        }
                    } else {
                        Text(snippet)
                            .font(.subheadline)
                            .foregroundStyle(.primary)
                            .lineLimit(3)
                            .multilineTextAlignment(.leading)
                    }

                    if let imgs = mark.images, !imgs.isEmpty, let annotationCommands {
                        IdeaImageStripView(
                            images: imgs,
                            commands: annotationCommands,
                            server: server,
                            thumbnailSize: 56
                        )
                    }

                    if let chapter = mark.chapter, !chapter.isEmpty, !mark.text.isEmpty {
                        Text(chapter)
                            .font(.caption2)
                            .foregroundStyle(.tertiary)
                            .lineLimit(1)
                    }

                    if cfi == nil {
                        Text(bookDockText("定位不可用"))
                            .font(.caption2)
                            .foregroundStyle(.orange)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(cfi == nil)

            Menu {
                if let onShareMark,
                   !mark.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ||
                   mark.note?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false {
                    Button {
                        onShareMark(mark)
                    } label: {
                        Label(bookDockText("分享"), systemImage: "square.and.arrow.up")
                    }
                }
                Button(bookDockText("编辑")) {
                    onEditMark(mark)
                }
                Button(bookDockText("删除"), role: .destructive) {
                    onDeleteMark(mark)
                }
            } label: {
                Image(systemName: "ellipsis")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .frame(width: 28, height: 28)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }
        .padding(.vertical, 4)
    }

    private func summaryMetric(value: String, label: String) -> some View {
        VStack(spacing: 4) {
            Text(value)
                .font(.headline.monospacedDigit())
                .foregroundStyle(.primary)
            Text(label)
                .font(.caption2)
                .foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity)
    }

    private func markIcon(_ type: ReaderMarkType) -> String {
        switch type {
        case .bookmark: return "bookmark.fill"
        case .highlight: return "highlighter"
        case .note: return "text.bubble.fill"
        }
    }

    private func markTint(_ type: ReaderMarkType) -> Color {
        switch type {
        case .bookmark: return .blue
        case .highlight: return .orange
        case .note: return .purple
        }
    }

    private func formatDuration(_ seconds: Int) -> String {
        if seconds < 60 { return bookDockText("\(seconds) 秒") }
        let minutes = seconds / 60
        return bookDockText("\(minutes) 分钟")
    }
}

#if DEBUG
#Preview("笔记") {
    Color(red: 0.98, green: 0.96, blue: 0.90)
        .ignoresSafeArea()
        .sheet(isPresented: .constant(true)) {
            ReaderRecordsSheet(
                records: ReaderDeviceRecords(
                    marks: [
                        ReaderMark(id: "1", type: .bookmark, cfiRange: "epubcfi(/6/4!/4/2)", cfiAnchor: "epubcfi(/6/4!/4/2)", text: "", note: nil, chapter: "第一章 科学边界", style: "underline", color: "yellow", revisionId: "rev-1", locationAvailable: true),
                        ReaderMark(id: "2", type: .highlight, cfiRange: "epubcfi(/6/4!/4/6)", cfiAnchor: nil, text: "整个宇宙将为你闪烁。", note: nil, chapter: "第一章 科学边界", style: "highlight", color: "yellow", revisionId: "rev-1", locationAvailable: true),
                        ReaderMark(id: "3", type: .note, cfiRange: "epubcfi(/6/4!/4/8)", cfiAnchor: nil, text: "物理学还存在吗？", note: "全书的核心悬念起点", chapter: "第二章 台球", style: "underline", color: "yellow", revisionId: "rev-1", locationAvailable: true),
                    ],
                    sessions: [
                        ReaderTime(id: "t1", startedAt: 0, endedAt: 900_000, durationSeconds: 900, date: "2026-11-26", timezone: "Asia/Shanghai"),
                    ],
                    status: .reading
                ),
                revisionID: "rev-1",
                fraction: 0.42,
                busy: false,
                onJump: { _ in },
                onEditMark: { _ in },
                onDeleteMark: { _ in }
            )
        }
}
#endif
