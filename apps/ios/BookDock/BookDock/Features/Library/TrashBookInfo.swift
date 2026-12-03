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
    let book: LibraryBookItem
    let model: AppModel

    var body: some View {
        if let deletedAt = book.deletedAt {
            let timing = TrashBookTiming(deletedAt: deletedAt, deadline: model.trashDeadline(for: book))
            TimelineView(.periodic(from: .now, by: 3_600)) { context in
                Label(timing.label(at: context.date), systemImage: "clock")
                    .font(.caption2.weight(.medium))
                    .foregroundStyle((timing.daysUntilCleanup(at: context.date) ?? 4) <= 3 ? Color.red : Color.secondary)
                    .accessibilityLabel(bookDockText("删除于 \(timing.deletedAt.formatted(date: .abbreviated, time: .omitted))"))
                    .accessibilityValue(timing.label(at: context.date))
            }
        }
    }
}
