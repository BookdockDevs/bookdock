import Foundation

enum RelativeTimeFormatting {
    static func relativeString(fromMs ms: Int, now: Date = Date()) -> String {
        let date = Date(timeIntervalSince1970: TimeInterval(ms) / 1000)
        let diff = now.timeIntervalSince(date)
        if diff < 60 {
            return bookDockText("刚刚")
        }
        let minutes = Int(diff / 60)
        if minutes < 60 {
            return "\(minutes)\(bookDockText("分钟前"))"
        }
        let hours = Int(diff / 3600)
        if hours < 24 {
            return "\(hours)\(bookDockText("小时前"))"
        }
        let days = Int(diff / 86_400)
        if days < 30 {
            return "\(days)\(bookDockText("天前"))"
        }

        let calendar = Calendar.current
        let sameYear = calendar.component(.year, from: date) == calendar.component(.year, from: now)
        if sameYear {
            return date.formatted(.dateTime.month().day())
        }
        return date.formatted(.dateTime.year().month().day())
    }

    static func fullDateTimeString(fromMs ms: Int) -> String {
        let date = Date(timeIntervalSince1970: TimeInterval(ms) / 1000)
        var components = Locale.Components(locale: .current)
        components.hourCycle = .zeroToTwentyThree
        return date.formatted(
            Date.FormatStyle(locale: Locale(components: components))
                .year().month().day().hour(.twoDigits(amPM: .omitted)).minute()
        )
    }
}
