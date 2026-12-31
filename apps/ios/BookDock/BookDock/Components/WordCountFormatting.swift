import Foundation

nonisolated func wordCountMetric(_ count: Int) -> (number: String, unit: String, text: String) {
    let language = UserDefaults.standard.string(forKey: "bookdock.app.language")
        ?? Bundle.main.preferredLocalizations.first
    let english = language?.hasPrefix("en") == true
    if count < 10_000 {
        let number = count.formatted()
        let unit = bookDockText("字")
        return (number, unit, number + (english ? " " : "") + unit)
    }
    let divisor = english ? 1_000.0 : 10_000.0
    let formatted = String(format: "%.1f", Double(count) / divisor)
    let number = formatted.hasSuffix(".0") ? String(formatted.dropLast(2)) : formatted
    let unit = bookDockText("万字")
    return (number, unit, number + unit)
}
