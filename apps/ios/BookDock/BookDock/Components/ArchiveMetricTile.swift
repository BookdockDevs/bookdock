import SwiftUI

struct ArchiveMetricTile<Value: View>: View {
    let label: String
    let icon: String
    let accent: Color
    @ViewBuilder let value: () -> Value

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .center) {
                Text(label)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.secondary)
                Spacer(minLength: 6)
                Image(systemName: icon)
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundStyle(accent)
                    .frame(width: 26, height: 26)
                    .background(accent.opacity(0.13), in: Circle())
            }
            value()
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .padding(14)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }
}

struct ArchiveMetricGrid<Item: Identifiable, Content: View>: View {
    let items: [Item]
    @ViewBuilder let content: (Item) -> Content

    var body: some View {
        let rows = stride(from: 0, to: items.count, by: 2).map { index in
            Array(items[index..<min(index + 2, items.count)])
        }

        Grid(horizontalSpacing: 12, verticalSpacing: 12) {
            ForEach(rows.indices, id: \.self) { rowIndex in
                let row = rows[rowIndex]
                GridRow {
                    content(row[0])
                    if row.count > 1 {
                        content(row[1])
                    } else {
                        Color.clear
                            .gridCellUnsizedAxes([.vertical])
                    }
                }
            }
        }
    }
}

struct ArchiveMetricNumberUnit: View {
    let number: String
    let unit: String
    var numberSize: CGFloat = 22
    var unitSize: CGFloat = 12

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 2) {
            Text(number)
                .font(.system(size: numberSize, weight: .bold, design: .rounded).monospacedDigit())
                .foregroundStyle(.primary)
            Text(unit)
                .font(.system(size: unitSize, weight: .medium))
                .foregroundStyle(.secondary)
        }
    }
}

struct ArchiveWordMetricHero: View {
    let words: Int
    var numberSize: CGFloat = 22
    var unitSize: CGFloat = 12

    var body: some View {
        if words >= 10_000 {
            ArchiveMetricNumberUnit(
                number: formatWordCountInTenThousands(words),
                unit: bookDockText("万字"),
                numberSize: numberSize,
                unitSize: unitSize
            )
        } else {
            ArchiveMetricNumberUnit(
                number: words.formatted(),
                unit: bookDockText("字"),
                numberSize: numberSize,
                unitSize: unitSize
            )
        }
    }
}
