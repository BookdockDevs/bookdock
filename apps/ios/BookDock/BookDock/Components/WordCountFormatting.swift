import Foundation

func formatWordCountInTenThousands(_ count: Int) -> String {
    let number = String(format: "%.1f", Double(count) / 10_000)
    return number.hasSuffix(".0") ? String(number.dropLast(2)) : number
}
