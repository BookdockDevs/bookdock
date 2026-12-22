import SwiftUI

struct TrashBookTiming {
    let deletedAt: Date
    let deadline: Date?

    init(deletedAt: Int, deadline: Int?) {
        self.deletedAt = Date(timeIntervalSince1970: Double(deletedAt) / 1_000)
        self.deadline = deadline.map { Date(timeIntervalSince1970: Double($0) / 1_000) }
    }

    func daysSinceDeletion(at date: Date) -> Int {
        Int(max(0, floor(date.timeIntervalSince(deletedAt) / 86_400)))
    }

    func daysUntilCleanup(at date: Date) -> Int? {
        deadline.map { Int(ceil($0.timeIntervalSince(date) / 86_400)) }
    }

    func label(at date: Date) -> String {
        if let days = daysUntilCleanup(at: date) {
            return days <= 0 ? bookDockText("即将清理") : bookDockText("\(days) 天后清理")
        }
        return bookDockText("已删除 \(daysSinceDeletion(at: date)) 天")
    }
}

struct TrashBookInfo: View {
    enum Style {
        case badge
        case pill
    }

    let book: LibraryBookItem
    let model: AppModel
    var style: Style = .badge

    var body: some View {
        if let deletedAt = book.deletedAt {
            let timing = TrashBookTiming(deletedAt: deletedAt, deadline: model.trashDeadline(for: book))
            TimelineView(.periodic(from: .now, by: 3_600)) { context in
                let warn = (timing.daysUntilCleanup(at: context.date) ?? 4) <= 3
                let label = Label(timing.label(at: context.date), systemImage: "clock")
                    .lineLimit(1)
                    .minimumScaleFactor(0.85)
                    .accessibilityLabel(bookDockText("删除于 \(timing.deletedAt.formatted(date: .abbreviated, time: .omitted))"))
                    .accessibilityValue(timing.label(at: context.date))

                switch style {
                case .pill:
                    label
                        .font(.system(size: 10, weight: .medium))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 7)
                        .padding(.vertical, 3)
                        .background(
                            warn ? Color.red.opacity(0.9) : Color.black.opacity(0.65),
                            in: Capsule()
                        )
                        .overlay {
                            Capsule()
                                .strokeBorder(warn ? Color.red.opacity(0.35) : Color.white.opacity(0.2), lineWidth: 0.5)
                        }
                case .badge:
                    label
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(warn ? Color.red : Color.secondary)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(
                            warn ? Color.red.opacity(0.1) : Color(.tertiarySystemFill),
                            in: RoundedRectangle(cornerRadius: 6, style: .continuous)
                        )
                        .overlay {
                            RoundedRectangle(cornerRadius: 6, style: .continuous)
                                .strokeBorder(warn ? Color.red.opacity(0.25) : Color(.separator).opacity(0.35), lineWidth: 0.5)
                        }
                }
            }
        }
    }
}
