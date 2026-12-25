import SwiftUI
import WidgetKit

struct ContinueReadingEntry: TimelineEntry {
    let date: Date
    let snapshot: WidgetSnapshot?
}

struct ContinueReadingProvider: TimelineProvider {
    func placeholder(in context: Context) -> ContinueReadingEntry {
        ContinueReadingEntry(date: .now, snapshot: WidgetSnapshotBuilder.sample)
    }

    func getSnapshot(in context: Context, completion: @escaping (ContinueReadingEntry) -> Void) {
        if context.isPreview {
            completion(ContinueReadingEntry(date: .now, snapshot: WidgetSnapshotBuilder.sample))
            return
        }
        let stored = WidgetSnapshotBuilder.currentSnapshot()
        completion(ContinueReadingEntry(date: .now, snapshot: stored))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<ContinueReadingEntry>) -> Void) {
        let built = WidgetSnapshotBuilder.buildTimeline()
        let entries = built.entries.map { ContinueReadingEntry(date: $0.date, snapshot: $0.snapshot) }
        completion(Timeline(entries: entries, policy: built.policy))
    }
}

struct ContinueReadingWidget: Widget {
    let kind = "BookDockContinueReadingWidget"

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: kind, provider: ContinueReadingProvider()) { entry in
            ContinueReadingWidgetView(entry: entry)
        }
        .configurationDisplayName(widgetText("继续阅读"))
        .description(widgetText("快速回到正在阅读的书籍，并轻览今日阅读进展。"))
        .supportedFamilies([.systemSmall, .systemMedium])
        .contentMarginsDisabled()
    }
}

private struct ContinueReadingWidgetView: View {
    @Environment(\.widgetFamily) private var family
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.widgetRenderingMode) private var renderingMode
    let entry: ContinueReadingEntry

    private var book: WidgetBookSnapshot? {
        entry.snapshot?.recentBook
    }

    private var goalSnapshot: WidgetGoalSnapshot? {
        entry.snapshot?.goals
    }

    private var destinationURL: URL {
        book?.deepLinkURL ?? BookDockDeepLink.archive.url
    }

    private var ambientColor: Color {
        WidgetTheme.ambientBackground(from: book?.ambientColor, colorScheme: colorScheme)
    }

    var body: some View {
        Group {
            if let book {
                switch family {
                case .systemMedium:
                    mediumView(book: book)
                default:
                    smallView(book: book)
                }
            } else {
                emptyView
            }
        }
        .widgetURL(destinationURL)
        .containerBackground(for: .widget) {
            if renderingMode == .fullColor {
                if book != nil {
                    ambientColor
                } else {
                    WidgetTheme.surfaceBackground
                }
            } else {
                Color.clear
            }
        }
    }

    // MARK: - Small Layout (Apple Books inspired calm cover + subtle footer bar)

    private func smallView(book: WidgetBookSnapshot) -> some View {
        VStack(spacing: 0) {
            HStack(alignment: .top) {
                coverArtwork(book: book, width: 68, height: 96, cornerRadius: 6)
                Spacer(minLength: 6)
                Image(systemName: "book.fill")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(.white.opacity(0.88))
                    .padding(.top, 2)
            }
            .padding(.horizontal, 14)
            .padding(.top, 14)
            .padding(.bottom, 10)

            Spacer(minLength: 0)

            footerStrip(book: book)
                .padding(.horizontal, 12)
                .padding(.vertical, 9)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(
                    renderingMode == .fullColor
                        ? Color.black.opacity(0.18)
                        : Color.primary.opacity(0.08)
                )
        }
        .foregroundStyle(renderingMode == .fullColor ? .white : .primary)
    }

    // MARK: - Medium Layout (Editorial Wide Single-Book Card)

    private func mediumView(book: WidgetBookSnapshot) -> some View {
        VStack(spacing: 0) {
            HStack(alignment: .center, spacing: 14) {
                coverArtwork(book: book, width: 70, height: 100, cornerRadius: 7)

                VStack(alignment: .leading, spacing: 5) {
                    HStack(alignment: .top, spacing: 6) {
                        Text(book.title)
                            .font(.system(size: 15, weight: .semibold))
                            .lineLimit(2)
                            .fixedSize(horizontal: false, vertical: true)
                        Spacer(minLength: 4)
                        Image(systemName: "book.fill")
                            .font(.system(size: 13, weight: .semibold))
                            .opacity(0.75)
                    }

                    if let author = book.author, !author.isEmpty {
                        Text(author)
                            .font(.caption)
                            .opacity(0.78)
                            .lineLimit(1)
                    }

                    Spacer(minLength: 2)

                    if let progress = book.progress {
                        let clamped = min(max(progress, 0), 1)
                        HStack(spacing: 8) {
                            GeometryReader { proxy in
                                ZStack(alignment: .leading) {
                                    Capsule()
                                        .fill(Color.white.opacity(renderingMode == .fullColor ? 0.24 : 0.16))
                                    Capsule()
                                        .fill(renderingMode == .fullColor ? Color.white.opacity(0.92) : WidgetTheme.accent)
                                        .frame(width: max(4, proxy.size.width * clamped))
                                        .widgetAccentable()
                                }
                            }
                            .frame(height: 4)

                            Text("\(Int(round(clamped * 100)))%")
                                .font(.caption2.monospacedDigit().weight(.medium))
                                .opacity(0.85)
                        }
                    }
                }
                .frame(maxHeight: 100)
            }
            .padding(.horizontal, 16)
            .padding(.top, 14)
            .padding(.bottom, 10)

            Spacer(minLength: 0)

            footerStrip(book: book)
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(
                    renderingMode == .fullColor
                        ? Color.black.opacity(0.18)
                        : Color.primary.opacity(0.08)
                )
        }
        .foregroundStyle(renderingMode == .fullColor ? .white : .primary)
    }

    // MARK: - Subtle Contextual Footer

    @ViewBuilder
    private func footerStrip(book: WidgetBookSnapshot) -> some View {
        if let goals = goalSnapshot, let dailyTarget = goals.goals.dailySeconds {
            let ratio = min(max(Double(goals.todaySeconds) / Double(dailyTarget), 0), 1)
            let completed = goals.todaySeconds >= dailyTarget
            let remaining = max(0, dailyTarget - goals.todaySeconds)

            HStack(spacing: 6) {
                miniGoalRing(ratio: ratio, completed: completed)
                if completed {
                    Text(widgetText("今日目标已达标"))
                        .font(.caption2.weight(.medium))
                        .lineLimit(1)
                } else {
                    Text(String(format: widgetText("距离目标还有 %@"), WidgetFormatters.durationShort(remaining)))
                        .font(.caption2.weight(.medium).monospacedDigit())
                        .lineLimit(1)
                        .minimumScaleFactor(0.85)
                }
            }
        } else if let progress = book.progress {
            HStack(spacing: 6) {
                Image(systemName: "bookmark.fill")
                    .font(.system(size: 10, weight: .medium))
                    .opacity(0.82)
                Text(String(format: widgetText("已读 %lld%% · 继续阅读"), Int(round(min(max(progress, 0), 1) * 100))))
                    .font(.caption2.weight(.medium).monospacedDigit())
                    .lineLimit(1)
                    .minimumScaleFactor(0.85)
            }
        } else {
            Text(book.title)
                .font(.caption2.weight(.medium))
                .lineLimit(1)
        }
    }

    private func miniGoalRing(ratio: Double, completed: Bool) -> some View {
        ZStack {
            Circle()
                .stroke(
                    renderingMode == .fullColor ? Color.white.opacity(0.30) : Color.primary.opacity(0.20),
                    lineWidth: 2
                )
            Circle()
                .trim(from: 0, to: max(0.02, ratio))
                .stroke(
                    renderingMode == .fullColor ? Color.white : WidgetTheme.accent,
                    style: StrokeStyle(lineWidth: 2, lineCap: .round)
                )
                .rotationEffect(.degrees(-90))
                .widgetAccentable()
            if completed {
                Image(systemName: "checkmark")
                    .font(.system(size: 6, weight: .bold))
            }
        }
        .frame(width: 13, height: 13)
    }

    @ViewBuilder
    private func coverArtwork(book: WidgetBookSnapshot, width: CGFloat, height: CGFloat, cornerRadius: CGFloat) -> some View {
        if let image = WidgetCoverLoader.loadImage(fileName: book.coverFileName) {
            Image(uiImage: image)
                .resizable()
                .aspectRatio(contentMode: .fill)
                .frame(width: width, height: height)
                .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
                .shadow(color: .black.opacity(0.28), radius: 5, x: 0, y: 3)
        } else {
            // Editorial typographic cover fallback when cover image is absent.
            ZStack(alignment: .bottomLeading) {
                RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .fill(
                        LinearGradient(
                            colors: [
                                Color.white.opacity(renderingMode == .fullColor ? 0.24 : 0.14),
                                Color.white.opacity(renderingMode == .fullColor ? 0.12 : 0.06),
                            ],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        )
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                            .strokeBorder(Color.white.opacity(0.22), lineWidth: 0.5)
                    )
                VStack(alignment: .leading, spacing: 3) {
                    Spacer(minLength: 0)
                    Text(book.title)
                        .font(.system(size: 11, weight: .semibold, design: .serif))
                        .lineLimit(3)
                        .minimumScaleFactor(0.8)
                    if let author = book.author, !author.isEmpty {
                        Text(author)
                            .font(.system(size: 8))
                            .opacity(0.75)
                            .lineLimit(1)
                    }
                }
                .padding(7)
            }
            .frame(width: width, height: height)
            .shadow(color: .black.opacity(0.20), radius: 4, x: 0, y: 2)
        }
    }

    private var emptyView: some View {
        VStack(alignment: .leading, spacing: 8) {
            Image(systemName: "books.vertical")
                .font(.title3)
                .foregroundStyle(WidgetTheme.accent)
                .widgetAccentable()
            Spacer(minLength: 0)
            Text(widgetText("继续阅读"))
                .font(.subheadline.weight(.semibold))
            Text(widgetText("打开书坞开始阅读"))
                .font(.caption)
                .foregroundStyle(.secondary)
        }
        .padding(16)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
    }
}

#if DEBUG
#Preview("继续阅读 · 小号（含目标）", as: .systemSmall) {
    ContinueReadingWidget()
} timeline: {
    ContinueReadingEntry(date: .now, snapshot: WidgetSnapshotBuilder.sample)
}

#Preview("继续阅读 · 中号（单本宽卡）", as: .systemMedium) {
    ContinueReadingWidget()
} timeline: {
    ContinueReadingEntry(date: .now, snapshot: WidgetSnapshotBuilder.sample)
}

#Preview("继续阅读 · 无目标", as: .systemSmall) {
    ContinueReadingWidget()
} timeline: {
    ContinueReadingEntry(date: .now, snapshot: WidgetSnapshotBuilder.sampleNoGoals)
}

#Preview("继续阅读 · 空态", as: .systemSmall) {
    ContinueReadingWidget()
} timeline: {
    ContinueReadingEntry(date: .now, snapshot: nil)
}
#endif
