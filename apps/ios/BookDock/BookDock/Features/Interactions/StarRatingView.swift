import SwiftUI

struct StarRatingView: View {
    let rating: Double?
    var maxRating: Int = 5
    var starSize: CGFloat = 16
    var interactive: Binding<Double?>? = nil

    private var effectiveValue: Double {
        interactive?.wrappedValue ?? rating ?? 0
    }

    var body: some View {
        HStack(spacing: interactive == nil ? 2 : 6) {
            ForEach(1...maxRating, id: \.self) { index in
                starIcon(for: index)
                    .font(.system(size: starSize))
                    .foregroundStyle(starColor(for: index))
                    .contentShape(Rectangle())
                    .gesture(
                        SpatialTapGesture()
                            .onEnded { value in
                                guard let binding = interactive else { return }
                                let halfThreshold = starSize * 0.6
                                let tapped = value.location.x < halfThreshold ? Double(index) - 0.5 : Double(index)
                                binding.wrappedValue = tapped
                            }
                    )
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(bookDockText("评分"))
        .accessibilityValue(rating.map { String(format: "%.1f", $0) } ?? bookDockText("暂无评分"))
    }

    private func starIcon(for index: Int) -> Image {
        let threshold = Double(index)
        if effectiveValue >= threshold {
            return Image(systemName: "star.fill")
        }
        if effectiveValue >= threshold - 0.5 {
            return Image(systemName: "star.leadinghalf.filled")
        }
        return Image(systemName: "star")
    }

    private func starColor(for index: Int) -> Color {
        let threshold = Double(index) - 0.5
        return effectiveValue >= threshold ? .orange : Color.secondary.opacity(0.35)
    }
}

#Preview("Star Rating") {
    struct PreviewHost: View {
        @State private var rating: Double? = 3.5
        var body: some View {
            VStack(spacing: 16) {
                StarRatingView(rating: 4.5, starSize: 16)
                StarRatingView(rating: rating, starSize: 28, interactive: $rating)
                Text(rating.map { String(format: "%.1f", $0) } ?? "—")
                    .font(.caption.monospacedDigit())
            }
            .padding()
        }
    }
    return PreviewHost()
}
