import Foundation
import SwiftUI
import UIKit
import WidgetKit

// MARK: - Localization

func widgetText(_ key: String) -> String {
    NSLocalizedString(key, bundle: .main, comment: "")
}

// MARK: - Editorial Theme (aligned with ArchiveTheme)

enum WidgetTheme {
    /// Editorial sage-teal primary accent matching ArchiveTheme.chartAccent.
    static let accent = Color(UIColor { traits in
        traits.userInterfaceStyle == .dark
            ? UIColor(red: 0.38, green: 0.70, blue: 0.61, alpha: 1)
            : UIColor(red: 0.19, green: 0.48, blue: 0.41, alpha: 1)
    })

    /// Warm amber accent matching ArchiveTheme.amberAccent for streaks.
    static let amber = Color(UIColor { traits in
        traits.userInterfaceStyle == .dark
            ? UIColor(red: 0.89, green: 0.67, blue: 0.36, alpha: 1)
            : UIColor(red: 0.76, green: 0.49, blue: 0.16, alpha: 1)
    })

    /// Soft card surface for calm editorial widgets.
    static let surfaceBackground = Color(UIColor { traits in
        traits.userInterfaceStyle == .dark
            ? UIColor(red: 0.11, green: 0.12, blue: 0.12, alpha: 1)
            : UIColor(red: 0.965, green: 0.965, blue: 0.955, alpha: 1)
    })

    /// Soft sage-tinted background for the decoupled Reading Statistics widget.
    static let statsSurfaceBackground = Color(UIColor { traits in
        traits.userInterfaceStyle == .dark
            ? UIColor(red: 0.10, green: 0.15, blue: 0.14, alpha: 1)
            : UIColor(red: 0.91, green: 0.96, blue: 0.94, alpha: 1)
    })

    /// Muted ambient wash derived from a book cover's dominant color.
    static func ambientBackground(from rgba: WidgetColorRGBA?, colorScheme: ColorScheme) -> Color {
        guard let rgba else {
            return colorScheme == .dark
                ? Color(red: 0.16, green: 0.17, blue: 0.16)
                : Color(red: 0.39, green: 0.42, blue: 0.39)
        }
        let ui = UIColor(red: rgba.r, green: rgba.g, blue: rgba.b, alpha: 1)
        var h: CGFloat = 0, s: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        guard ui.getHue(&h, saturation: &s, brightness: &b, alpha: &a) else {
            return Color(red: rgba.r, green: rgba.g, blue: rgba.b)
        }
        // Keep the backdrop restrained and legible under white foreground elements.
        let mutedSat = min(max(s * 0.42, 0.08), 0.30)
        let targetBri: CGFloat = colorScheme == .dark ? 0.24 : 0.42
        return Color(hue: Double(h), saturation: Double(mutedSat), brightness: Double(targetBri))
    }
}

// MARK: - Brand Mark Vector Shape (32x32 viewBox from official BookDock logo)

struct BookDockBrandMarkShape: Shape {
    func path(in rect: CGRect) -> Path {
        let side = min(rect.width, rect.height)
        let scale = side / 32.0
        let ox = rect.midX - side / 2.0
        let oy = rect.midY - side / 2.0

        func pt(_ x: CGFloat, _ y: CGFloat) -> CGPoint {
            CGPoint(x: ox + x * scale, y: oy + y * scale)
        }

        var path = Path()

        // Main right sail
        path.move(to: pt(15.2, 3.2))
        path.addCurve(to: pt(16.8, 2.5), control1: pt(15.2, 2.4), control2: pt(16.1, 2.0))
        path.addCurve(to: pt(25.3, 18.8), control1: pt(22.4, 6.6), control2: pt(25.6, 12.2))
        path.addCurve(to: pt(23.9, 19.9), control1: pt(25.3, 19.5), control2: pt(24.6, 20.0))
        path.addCurve(to: pt(15.2, 20.0), control1: pt(20.8, 19.3), control2: pt(17.8, 19.4))
        path.addLine(to: pt(15.2, 3.2))
        path.closeSubpath()

        // Secondary left sail
        path.move(to: pt(13.2, 8.2))
        path.addCurve(to: pt(11.8, 7.7), control1: pt(13.2, 7.5), control2: pt(12.3, 7.2))
        path.addCurve(to: pt(6.8, 18.9), control1: pt(8.4, 10.9), control2: pt(6.6, 14.7))
        path.addCurve(to: pt(8.1, 19.9), control1: pt(6.8, 19.5), control2: pt(7.4, 20.0))
        path.addCurve(to: pt(13.2, 19.8), control1: pt(9.9, 19.5), control2: pt(11.6, 19.4))
        path.addLine(to: pt(13.2, 8.2))
        path.closeSubpath()

        // Open-book hull
        path.move(to: pt(2.6, 22.8))
        path.addCurve(to: pt(15.6, 22.9), control1: pt(7.2, 21.4), control2: pt(11.7, 21.4))
        path.addCurve(to: pt(16.4, 22.9), control1: pt(15.9, 23.0), control2: pt(16.1, 23.0))
        path.addCurve(to: pt(29.4, 22.8), control1: pt(20.3, 21.4), control2: pt(24.8, 21.4))
        path.addCurve(to: pt(29.8, 24.3), control1: pt(30.1, 23.0), control2: pt(30.3, 23.8))
        path.addCurve(to: pt(16.8, 28.6), control1: pt(27.2, 26.8), control2: pt(22.2, 27.6))
        path.addCurve(to: pt(15.2, 28.6), control1: pt(16.3, 28.7), control2: pt(15.7, 28.7))
        path.addCurve(to: pt(2.2, 24.3), control1: pt(9.8, 27.6), control2: pt(4.8, 26.8))
        path.addCurve(to: pt(2.6, 22.8), control1: pt(1.7, 23.8), control2: pt(1.9, 23.0))
        path.closeSubpath()

        return path
    }
}

// MARK: - Arc Gauge Shape (matching ArchiveGoalsView)

struct WidgetArcGaugeShape: Shape {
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

// MARK: - Duration & Number Formatting

enum WidgetFormatters {
    static func durationShort(_ seconds: Int) -> String {
        let clamped = max(0, seconds)
        guard clamped > 0 else { return String(format: widgetText("%lld分钟"), 0) }
        let totalMinutes = clamped / 60
        if totalMinutes < 1 {
            return widgetText("< 1分钟")
        }
        let hours = totalMinutes / 60
        let minutes = totalMinutes % 60
        if hours == 0 {
            return String(format: widgetText("%lld分钟"), minutes)
        }
        if minutes == 0 || hours >= 100 {
            return String(format: widgetText("%lld小时"), hours)
        }
        return String(format: widgetText("%lld小时%lld分"), hours, minutes)
    }

    static func durationPair(_ seconds: Int) -> (hours: Int, minutes: Int) {
        let totalMinutes = max(0, seconds) / 60
        return (totalMinutes / 60, totalMinutes % 60)
    }

    static func compactHero(_ seconds: Int) -> (value: String, unit: String) {
        let clamped = max(0, seconds)
        if clamped > 0 && clamped < 60 {
            return ("<1", widgetText("分钟"))
        }
        let totalMinutes = clamped / 60
        if totalMinutes >= 60 {
            let hours = Double(totalMinutes) / 60.0
            let formatted = hours.truncatingRemainder(dividingBy: 1) < 0.05
                ? "\(Int(hours))"
                : String(format: "%.1f", hours)
            return (formatted, widgetText("小时"))
        }
        return ("\(totalMinutes)", widgetText("分钟"))
    }

    static func wordCount(_ words: Int) -> String {
        if words >= 10_000 {
            let english = Bundle.main.preferredLocalizations.first?.hasPrefix("en") == true
            return String(format: widgetText("%.1f万字"), Double(words) / (english ? 1_000.0 : 10_000.0))
        }
        return String(format: widgetText("%lld字"), words)
    }
}

// MARK: - Cover Loader

enum WidgetCoverLoader {
    static func loadImage(fileName: String?) -> UIImage? {
        guard let fileName,
              let url = BookDockWidgetStore.coverURL(for: fileName),
              let data = try? Data(contentsOf: url) else {
            return nil
        }
        return UIImage(data: data)
    }
}

// MARK: - Timeline & Sample Snapshot

enum WidgetSnapshotBuilder {
    static func currentSnapshot(for date: Date = .now) -> WidgetSnapshot? {
        BookDockWidgetStore.load()?.projected(at: date)
    }

    static func buildTimeline(for date: Date = .now) -> (entries: [(date: Date, snapshot: WidgetSnapshot?)], policy: TimelineReloadPolicy) {
        guard let stored = BookDockWidgetStore.load() else {
            return ([(date, nil)], .after(Calendar.current.date(byAdding: .hour, value: 4, to: date) ?? date.addingTimeInterval(14_400)))
        }

        var dates: [Date] = [date]
        dates.append(contentsOf: WidgetSnapshot.nextBoundaryDates(after: date))
        let entries = dates.map { entryDate in
            (date: entryDate, snapshot: Optional(stored.projected(at: entryDate)))
        }
        return (entries, .atEnd)
    }

    static var sample: WidgetSnapshot {
        let now = Date()
        let cal = Calendar.current
        let monday = WidgetSnapshot.mondayStart(for: now, calendar: cal)
        let sampleDurations = [2400, 1500, 3100, 900, 2700, 1800, 1320]
        let daily: [WidgetDailyBar] = (0..<7).compactMap { offset in
            guard let day = cal.date(byAdding: .day, value: offset, to: monday) else { return nil }
            return WidgetDailyBar(
                date: WidgetSnapshot.dayKey(for: day, calendar: cal),
                durationSeconds: sampleDurations[offset]
            )
        }
        return WidgetSnapshot(
            updatedAt: now,
            goals: WidgetGoalSnapshot(
                todaySeconds: 1560, // 26 min
                weekSeconds: 13_720, // 3h 48m
                yearlyFinishedBooks: 9,
                currentStreak: 12,
                goals: WidgetGoalsConfig(dailyMinutes: 30, weeklyMinutes: 240, yearlyBooks: 24)
            ),
            recentBook: WidgetBookSnapshot(
                source: "device",
                bookID: "sample",
                title: widgetText("未来简史"),
                author: widgetText("尤瓦尔·赫拉利"),
                progress: 0.42,
                coverFileName: nil,
                ambientColor: WidgetColorRGBA(r: 0.36, g: 0.45, b: 0.41, a: 1)
            ),
            weekStats: WidgetStatsBucket(
                durationSeconds: 13_720,
                finishedBooks: 1,
                readingDays: 6,
                totalBooks: 3,
                totalWordsRead: 84_000,
                longestStreak: 12
            ),
            monthStats: WidgetStatsBucket(
                durationSeconds: 46_800,
                finishedBooks: 3,
                readingDays: 19,
                totalBooks: 5,
                totalWordsRead: 320_000,
                longestStreak: 12
            ),
            yearStats: WidgetStatsBucket(
                durationSeconds: 194_400,
                finishedBooks: 9,
                readingDays: 92,
                totalBooks: 14,
                totalWordsRead: 1_280_000,
                longestStreak: 21
            ),
            allTimeStats: WidgetStatsBucket(
                durationSeconds: 512_000,
                finishedBooks: 28,
                readingDays: 245,
                totalBooks: 42,
                totalWordsRead: 3_640_000,
                longestStreak: 28
            ),
            recentDaily: daily
        )
    }

    static var sampleNoGoals: WidgetSnapshot {
        var copy = sample
        copy.goals.goals = WidgetGoalsConfig(dailyMinutes: nil, weeklyMinutes: nil, yearlyBooks: nil)
        return copy
    }

    static var sampleCompleted: WidgetSnapshot {
        var copy = sample
        copy.goals.todaySeconds = 2100 // 35 min >= 30 min
        copy.goals.weekSeconds = 15_600 // 260 min >= 240 min
        return copy
    }
}
