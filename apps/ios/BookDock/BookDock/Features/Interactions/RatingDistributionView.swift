import SwiftUI

struct RatingDistributionView: View {
    let summary: InstanceReviewContext.Summary

    private var starCounts: [(stars: Int, count: Int)] {
        var counts: [Int: Int] = [5: 0, 4: 0, 3: 0, 2: 0, 1: 0]
        for bucket in summary.distribution {
            let star: Int
            if bucket.rating > 4.0 {
                star = 5
            } else if bucket.rating > 3.0 {
                star = 4
            } else if bucket.rating > 2.0 {
                star = 3
            } else if bucket.rating > 1.0 {
                star = 2
            } else {
                star = 1
            }
            counts[star, default: 0] += bucket.count
        }
        return [5, 4, 3, 2, 1].map { ($0, counts[$0] ?? 0) }
    }

    private var totalRated: Int {
        let sum = starCounts.reduce(0) { $0 + $1.count }
        return max(sum, summary.count)
    }

    var body: some View {
        HStack(alignment: .center, spacing: 18) {
            VStack(alignment: .center, spacing: 4) {
                if let average = summary.average {
                    Text(String(format: "%.1f", average))
                        .font(.system(size: 32, weight: .bold).monospacedDigit())
                        .foregroundStyle(.primary)
                    StarRatingView(rating: (average * 2).rounded() / 2, starSize: 12)
                } else {
                    Text("—")
                        .font(.title.weight(.bold))
                        .foregroundStyle(.secondary)
                }
                Text("\(summary.count) \(bookDockText("人评分"))")
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(.secondary)
            }
            .frame(minWidth: 74)

            VStack(spacing: 4) {
                ForEach(starCounts, id: \.stars) { row in
                    let ratio: Double = totalRated > 0 ? Double(row.count) / Double(totalRated) : 0
                    HStack(spacing: 6) {
                        Text("\(row.stars)★")
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.secondary)
                            .frame(width: 22, alignment: .trailing)

                        GeometryReader { proxy in
                            ZStack(alignment: .leading) {
                                Capsule()
                                    .fill(Color(.tertiarySystemFill))
                                Capsule()
                                    .fill(Color.orange.opacity(0.85))
                                    .frame(width: max(row.count > 0 ? 4 : 0, proxy.size.width * ratio))
                            }
                        }
                        .frame(height: 6)

                        Text("\(row.count)")
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.tertiary)
                            .frame(width: 22, alignment: .trailing)
                    }
                    .frame(height: 12)
                }
            }
        }
        .padding(14)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }
}
