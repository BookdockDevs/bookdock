import SwiftUI

struct ReaderEndOfBookOverlay: View {
    let bookTitle: String
    let summary: ReadingCompletionSummary
    let busy: Bool
    let onMarkFinished: () -> Void
    let onReturnToBook: () -> Void
    let onCloseBook: () -> Void

    private var isFinished: Bool {
        summary.status == .finished
    }

    private var cleanedTitle: String {
        let trimmed = bookTitle.trimmingCharacters(in: .whitespacesAndNewlines)
        let stripped = trimmed
            .replacingOccurrences(of: "^《", with: "", options: .regularExpression)
            .replacingOccurrences(of: "》$", with: "", options: .regularExpression)
        return stripped.isEmpty ? bookDockText("当前书籍") : stripped
    }

    private var durationValueText: String {
        let total = max(0, summary.durationSeconds)
        let hours = total / 3_600
        let minutes = (total % 3_600) / 60
        let effectiveMinutes = hours > 0 ? minutes : (total > 0 ? max(1, minutes) : 0)
        if hours > 0 && effectiveMinutes > 0 {
            return "\(hours) " + bookDockText("小时") + " \(effectiveMinutes) " + bookDockText("分钟")
        } else if hours > 0 {
            return "\(hours) " + bookDockText("小时")
        } else {
            return "\(effectiveMinutes) " + bookDockText("分钟")
        }
    }

    private var readingDaysText: String {
        let days = max(summary.readingDays, summary.durationSeconds > 0 ? 1 : 0)
        return "\(days) " + bookDockText("天")
    }

    private var annotationsText: String {
        "\(summary.annotationCount) " + bookDockText("条")
    }

    private var formattedStartDate: String? {
        guard let raw = summary.firstReadingDate?.trimmingCharacters(in: .whitespacesAndNewlines),
              !raw.isEmpty else { return nil }
        let parts = raw.split(separator: "-")
        if parts.count == 3, let month = Int(parts[1]), let day = Int(parts[2]) {
            return String(format: bookDockText("%lld月%lld日"), month, day)
        }
        return raw
    }

    var body: some View {
        ZStack {
            Color.black.opacity(0.28)
                .ignoresSafeArea()
                .onTapGesture(perform: onReturnToBook)

            VStack(spacing: 20) {
                VStack(spacing: 8) {
                    Text(isFinished ? bookDockText("已读完") : bookDockText("全书完"))
                        .font(.title2.weight(.bold))
                        .foregroundStyle(.primary)

                    Text("《\(cleanedTitle)》")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                        .multilineTextAlignment(.center)
                }

                if isFinished {
                    VStack(spacing: 8) {
                        ZStack {
                            Circle()
                                .strokeBorder(Color.primary.opacity(0.22), lineWidth: 1.5)
                                .frame(width: 72, height: 72)
                            Circle()
                                .fill(Color.primary.opacity(0.06))
                                .frame(width: 64, height: 64)
                            Image(systemName: "checkmark")
                                .font(.title2.weight(.semibold))
                                .foregroundStyle(.primary)
                        }
                        Text(bookDockText("阅读成就"))
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                    }
                }

                VStack(spacing: 0) {
                    HStack(spacing: 0) {
                        metricColumn(
                            label: bookDockText("累计时长"),
                            value: durationValueText
                        )
                        Divider()
                            .frame(height: 34)
                        metricColumn(
                            label: bookDockText("阅读天数"),
                            value: readingDaysText
                        )
                        Divider()
                            .frame(height: 34)
                        metricColumn(
                            label: bookDockText("想法笔记"),
                            value: annotationsText
                        )
                    }
                    .padding(.vertical, 16)

                    if let formattedStartDate {
                        Divider()
                            .opacity(0.5)
                        Text(String(format: bookDockText("%@ 开始阅读"), formattedStartDate))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .padding(.vertical, 10)
                    }
                }
                .background(Color(.tertiarySystemFill).opacity(0.65), in: RoundedRectangle(cornerRadius: 16, style: .continuous))

                VStack(spacing: 10) {
                    if !isFinished {
                        Button(action: onMarkFinished) {
                            HStack(spacing: 8) {
                                if busy {
                                    ProgressView()
                                        .tint(Color(.systemBackground))
                                }
                                Text(busy ? bookDockText("正在标记…") : bookDockText("标记为已读完"))
                                    .font(.subheadline.weight(.semibold))
                            }
                            .frame(maxWidth: .infinity)
                            .frame(height: 46)
                            .foregroundStyle(Color(.systemBackground))
                            .background(Color.primary, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                        }
                        .buttonStyle(.plain)
                        .disabled(busy)
                    } else {
                        Button(action: onCloseBook) {
                            Text(bookDockText("返回书库"))
                                .font(.subheadline.weight(.semibold))
                                .frame(maxWidth: .infinity)
                                .frame(height: 46)
                                .foregroundStyle(Color(.systemBackground))
                                .background(Color.primary, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                        }
                        .buttonStyle(.plain)
                    }

                    Button(action: onReturnToBook) {
                        Text(bookDockText("返回正文"))
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .frame(height: 34)
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(24)
            .frame(maxWidth: 360)
            .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 24, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 24, style: .continuous)
                    .strokeBorder(Color.primary.opacity(0.10), lineWidth: 0.5)
            )
            .shadow(color: .black.opacity(0.14), radius: 24, y: 10)
            .padding(.horizontal, 24)
        }
        .tint(.primary)
    }

    private func metricColumn(label: String, value: String) -> some View {
        VStack(spacing: 4) {
            Text(label)
                .font(.caption2)
                .foregroundStyle(.secondary)
            Text(value)
                .font(.subheadline.weight(.semibold).monospacedDigit())
                .foregroundStyle(.primary)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
        }
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 4)
    }
}

#Preview("Unfinished") {
    ReaderEndOfBookOverlay(
        bookTitle: "《三体》",
        summary: ReadingCompletionSummary(
            status: .reading,
            durationSeconds: 7_500,
            readingDays: 6,
            annotationCount: 14,
            firstReadingDate: "2026-10-12",
            hasCompleteStatistics: true
        ),
        busy: false,
        onMarkFinished: {},
        onReturnToBook: {},
        onCloseBook: {}
    )
}

#Preview("Finished") {
    ReaderEndOfBookOverlay(
        bookTitle: "悉达多",
        summary: ReadingCompletionSummary(
            status: .finished,
            durationSeconds: 18_420,
            readingDays: 11,
            annotationCount: 29,
            firstReadingDate: "2026-09-03",
            hasCompleteStatistics: true
        ),
        busy: false,
        onMarkFinished: {},
        onReturnToBook: {},
        onCloseBook: {}
    )
}
