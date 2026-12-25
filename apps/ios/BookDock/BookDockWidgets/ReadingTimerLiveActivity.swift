import ActivityKit
import AppIntents
import SwiftUI
import WidgetKit

struct ReadingTimerLiveActivity: Widget {
    private static let islandAccent = Color(red: 0.44, green: 0.78, blue: 0.68)
    private static let islandAccentText = Color(red: 0.70, green: 0.94, blue: 0.86)
    private static let pausedAccent = Color(red: 0.93, green: 0.72, blue: 0.40)
    private static let pausedAccentText = Color(red: 0.99, green: 0.86, blue: 0.62)

    var body: some WidgetConfiguration {
        ActivityConfiguration(for: ReadingTimerActivityAttributes.self) { context in
            lockScreenView(context: context)
                .widgetURL(bookDestination(for: context.attributes))
                .activityBackgroundTint(Color.black.opacity(0.56))
                .activitySystemActionForegroundColor(.white)
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.bottom) {
                    VStack(spacing: 12) {
                        HStack(alignment: .center, spacing: 12) {
                            progressRingBadge(state: context.state, size: 36, lineWidth: 2.5, iconSize: 14)

                            VStack(alignment: .leading, spacing: 2) {
                                Text(context.attributes.bookTitle)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.white)
                                    .lineLimit(1)
                                    .truncationMode(.tail)
                                Text(subtitleText(for: context.state))
                                    .font(.caption)
                                    .foregroundStyle(.white.opacity(0.68))
                                    .lineLimit(1)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)

                            timerReadout(state: context.state, fontSize: 22, maxWidth: 92)
                                .foregroundStyle(context.state.isPaused ? Self.pausedAccentText : .white)
                        }

                        HStack(spacing: 10) {
                            Button(intent: ToggleReadingTimerLiveActivityIntent()) {
                                Label(
                                    context.state.isPaused ? widgetText("继续") : widgetText("暂停"),
                                    systemImage: context.state.isPaused ? "play.fill" : "pause.fill"
                                )
                                .font(.subheadline.weight(.semibold))
                                .frame(maxWidth: .infinity)
                                .frame(height: 38)
                                .background(buttonTint(for: context.state).opacity(0.28), in: Capsule())
                                .foregroundStyle(buttonTextColor(for: context.state))
                            }
                            .buttonStyle(.plain)

                            Link(destination: BookDockDeepLink.readerStopTimer.url) {
                                Label(widgetText("结束"), systemImage: "stop.fill")
                                    .font(.subheadline.weight(.semibold))
                                    .frame(maxWidth: .infinity)
                                    .frame(height: 38)
                                    .background(Color.white.opacity(0.16), in: Capsule())
                                    .foregroundStyle(.white.opacity(0.92))
                            }
                        }
                    }
                    .padding(.horizontal, 4)
                    .padding(.bottom, 2)
                }
            } compactLeading: {
                Group {
                    if context.state.isPaused {
                        Image(systemName: "pause.fill")
                            .font(.system(size: 12, weight: .semibold))
                    } else {
                        BookDockBrandMarkShape()
                            .frame(width: 15, height: 15)
                    }
                }
                .foregroundStyle(buttonTint(for: context.state))
                .padding(.leading, 2)
            } compactTrailing: {
                compactTrailingView(state: context.state)
                    .padding(.trailing, 2)
            } minimal: {
                Group {
                    if context.state.isPaused {
                        Image(systemName: "pause.fill")
                            .font(.system(size: 12, weight: .semibold))
                    } else {
                        BookDockBrandMarkShape()
                            .frame(width: 15, height: 15)
                    }
                }
                .foregroundStyle(buttonTint(for: context.state))
            }
            .widgetURL(bookDestination(for: context.attributes))
            .keylineTint(buttonTint(for: context.state))
        }
    }

    // MARK: - Lock Screen & StandBy Single-Row Native Banner

    private func lockScreenView(context: ActivityViewContext<ReadingTimerActivityAttributes>) -> some View {
        HStack(alignment: .center, spacing: 12) {
            progressRingBadge(state: context.state, size: 38, lineWidth: 2.5, iconSize: 15)

            VStack(alignment: .leading, spacing: 3) {
                Text(context.attributes.bookTitle)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.white)
                    .lineLimit(1)
                    .truncationMode(.tail)
                Text(subtitleText(for: context.state))
                    .font(.caption)
                    .foregroundStyle(.white.opacity(0.70))
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            timerReadout(state: context.state, fontSize: 22, maxWidth: 82)
                .foregroundStyle(context.state.isPaused ? Self.pausedAccentText : .white)

            HStack(spacing: 8) {
                Button(intent: ToggleReadingTimerLiveActivityIntent()) {
                    Image(systemName: context.state.isPaused ? "play.fill" : "pause.fill")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(buttonTextColor(for: context.state))
                        .frame(width: 38, height: 38)
                        .background(buttonTint(for: context.state).opacity(0.30), in: Circle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(context.state.isPaused ? widgetText("继续计时") : widgetText("暂停计时"))

                Link(destination: BookDockDeepLink.readerStopTimer.url) {
                    Image(systemName: "stop.fill")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(.white.opacity(0.92))
                        .frame(width: 38, height: 38)
                        .background(Color.white.opacity(0.18), in: Circle())
                }
                .accessibilityLabel(widgetText("结束并保存"))
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 14)
    }

    // MARK: - Circular Book Progress Ring Badge (geometrically balanced with right action circles)

    private func progressRingBadge(
        state: ReadingTimerActivityAttributes.ContentState,
        size: CGFloat,
        lineWidth: CGFloat,
        iconSize: CGFloat
    ) -> some View {
        let ratio = min(max(state.progress ?? 0, 0), 1)
        let ringColor = buttonTint(for: state)

        return ZStack {
            Circle()
                .fill(ringColor.opacity(0.14))

            Circle()
                .stroke(Color.white.opacity(0.16), lineWidth: lineWidth)
                .padding(lineWidth / 2)

            if ratio > 0 {
                Circle()
                    .trim(from: 0, to: max(0.02, ratio))
                    .stroke(
                        ringColor,
                        style: StrokeStyle(lineWidth: lineWidth, lineCap: .round)
                    )
                    .rotationEffect(.degrees(-90))
                    .padding(lineWidth / 2)
            }

            if state.isPaused {
                Image(systemName: "pause.fill")
                    .font(.system(size: iconSize, weight: .semibold))
                    .foregroundStyle(buttonTextColor(for: state))
            } else {
                BookDockBrandMarkShape()
                    .fill(buttonTextColor(for: state))
                    .frame(width: iconSize + 4, height: iconSize + 4)
            }
        }
        .frame(width: size, height: size)
    }

    @ViewBuilder
    private func compactTrailingView(state: ReadingTimerActivityAttributes.ContentState) -> some View {
        if state.isPaused {
            Text(formatClock(state.accumulatedSeconds))
                .font(.caption2.weight(.semibold).monospacedDigit())
                .foregroundStyle(Self.pausedAccentText)
                .frame(maxWidth: 46, alignment: .trailing)
        } else {
            Text(timerInterval: state.timerReferenceDate...Date.distantFuture, countsDown: false)
                .font(.caption2.weight(.semibold).monospacedDigit())
                .foregroundStyle(.white)
                .multilineTextAlignment(.trailing)
                .frame(maxWidth: 46, alignment: .trailing)
        }
    }

    @ViewBuilder
    private func timerReadout(
        state: ReadingTimerActivityAttributes.ContentState,
        fontSize: CGFloat,
        maxWidth: CGFloat
    ) -> some View {
        if !state.isPaused {
            Text(timerInterval: state.timerReferenceDate...Date.distantFuture, countsDown: false)
                .font(.system(size: fontSize, weight: .semibold, design: .rounded).monospacedDigit())
                .lineLimit(1)
                .minimumScaleFactor(0.75)
                .multilineTextAlignment(.trailing)
                .frame(maxWidth: maxWidth, alignment: .trailing)
        } else {
            Text(formatClock(state.accumulatedSeconds))
                .font(.system(size: fontSize, weight: .semibold, design: .rounded).monospacedDigit())
                .lineLimit(1)
                .minimumScaleFactor(0.75)
                .frame(maxWidth: maxWidth, alignment: .trailing)
        }
    }

    private func buttonTint(for state: ReadingTimerActivityAttributes.ContentState) -> Color {
        state.isPaused ? Self.pausedAccent : Self.islandAccent
    }

    private func buttonTextColor(for state: ReadingTimerActivityAttributes.ContentState) -> Color {
        state.isPaused ? Self.pausedAccentText : Self.islandAccentText
    }

    private func statusLabel(for state: ReadingTimerActivityAttributes.ContentState) -> String {
        state.isPaused ? widgetText("已暂停") : widgetText("阅读计时")
    }

    private func subtitleText(for state: ReadingTimerActivityAttributes.ContentState) -> String {
        var parts: [String] = [statusLabel(for: state)]
        if let progress = state.progress {
            parts.append("\(Int(round(min(max(progress, 0), 1) * 100)))%")
        }
        return parts.joined(separator: " · ")
    }

    private func bookDestination(for attributes: ReadingTimerActivityAttributes) -> URL {
        BookDockDeepLink.book(source: attributes.bookSource, id: attributes.bookID).url
    }

    private func formatClock(_ totalSeconds: Int) -> String {
        let clamped = max(0, totalSeconds)
        let hours = clamped / 3600
        let minutes = (clamped % 3600) / 60
        let seconds = clamped % 60
        if hours > 0 {
            return String(format: "%d:%02d:%02d", hours, minutes, seconds)
        }
        return String(format: "%02d:%02d", minutes, seconds)
    }
}

#if DEBUG
private extension ReadingTimerActivityAttributes {
    static var preview: ReadingTimerActivityAttributes {
        ReadingTimerActivityAttributes(
            bookTitle: widgetText("未来简史"),
            bookAuthor: widgetText("尤瓦尔·赫拉利"),
            bookSource: "device",
            bookID: "sample"
        )
    }
}

#Preview("锁屏 · 手动计时中", as: .content, using: ReadingTimerActivityAttributes.preview) {
    ReadingTimerLiveActivity()
} contentStates: {
    ReadingTimerActivityAttributes.ContentState(
        timerReferenceDate: Date().addingTimeInterval(-1080),
        accumulatedSeconds: 1080,
        isPaused: false,
        progress: 0.42
    )
    ReadingTimerActivityAttributes.ContentState(
        timerReferenceDate: Date().addingTimeInterval(-1080),
        accumulatedSeconds: 1080,
        isPaused: true,
        progress: 0.42
    )
}

#Preview("灵动岛 · 展开态", as: .dynamicIsland(.expanded), using: ReadingTimerActivityAttributes.preview) {
    ReadingTimerLiveActivity()
} contentStates: {
    ReadingTimerActivityAttributes.ContentState(
        timerReferenceDate: Date().addingTimeInterval(-1080),
        accumulatedSeconds: 1080,
        isPaused: false,
        progress: 0.42
    )
    ReadingTimerActivityAttributes.ContentState(
        timerReferenceDate: Date().addingTimeInterval(-1080),
        accumulatedSeconds: 1080,
        isPaused: true,
        progress: 0.42
    )
}

#Preview("灵动岛 · 紧凑态", as: .dynamicIsland(.compact), using: ReadingTimerActivityAttributes.preview) {
    ReadingTimerLiveActivity()
} contentStates: {
    ReadingTimerActivityAttributes.ContentState(
        timerReferenceDate: Date().addingTimeInterval(-1080),
        accumulatedSeconds: 1080,
        isPaused: false,
        progress: 0.42
    )
    ReadingTimerActivityAttributes.ContentState(
        timerReferenceDate: Date().addingTimeInterval(-1080),
        accumulatedSeconds: 1080,
        isPaused: true,
        progress: 0.42
    )
}

#Preview("灵动岛 · 极简态", as: .dynamicIsland(.minimal), using: ReadingTimerActivityAttributes.preview) {
    ReadingTimerLiveActivity()
} contentStates: {
    ReadingTimerActivityAttributes.ContentState(
        timerReferenceDate: Date().addingTimeInterval(-1080),
        accumulatedSeconds: 1080,
        isPaused: false,
        progress: 0.42
    )
    ReadingTimerActivityAttributes.ContentState(
        timerReferenceDate: Date().addingTimeInterval(-1080),
        accumulatedSeconds: 1080,
        isPaused: true,
        progress: 0.42
    )
}
#endif
