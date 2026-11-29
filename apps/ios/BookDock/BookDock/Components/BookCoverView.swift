import SwiftUI
import UIKit

@MainActor
private final class CoverImageCache {
    static let shared = CoverImageCache()
    private let cache = NSCache<NSString, UIImage>()

    func image(for key: String) -> UIImage? {
        cache.object(forKey: key as NSString)
    }

    func store(_ image: UIImage, for key: String) {
        cache.setObject(image, forKey: key as NSString)
    }
}

struct BookCoverView: View {
    let book: LibraryBookItem
    let server: BookDockServer?
    var compact = false
    var dense = false
    var paletteOverride: String? = nil

    @Environment(\.colorScheme) private var colorScheme
    @State private var image: UIImage?

    private var palette: MorandiPalette {
        MorandiPalette.palette(for: book.paletteSeed, customID: paletteOverride ?? book.customPaletteId)
    }

    var body: some View {
        let radius: CGFloat = compact ? 6 : 10
        ZStack(alignment: .bottom) {
            if let image {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFit()
                    .clipShape(RoundedRectangle(cornerRadius: radius, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: radius, style: .continuous)
                            .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
                    )
            } else {
                placeholderCover
                    .clipShape(RoundedRectangle(cornerRadius: radius, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: radius, style: .continuous)
                            .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
                    )
            }
        }
        .aspectRatio(2.0 / 3.0, contentMode: .fit)
        .task(id: book.coverBookID) {
            await loadCoverIfNeeded()
        }
    }

    private var placeholderCover: some View {
        let bg = palette.background(for: colorScheme)
        let fg = palette.foreground(for: colorScheme)
        return ZStack(alignment: .leading) {
            bg
            // Subtle spine groove on the left edge
            Rectangle()
                .fill(fg.opacity(0.10))
                .frame(width: compact ? 3 : 6)

            if !compact {
                VStack(alignment: .leading, spacing: 6) {
                    Text(book.format.uppercased())
                        .font(.system(size: 9, weight: .semibold, design: .rounded))
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(fg.opacity(0.12), in: Capsule())
                        .foregroundStyle(fg.opacity(0.85))

                    Spacer(minLength: 4)

                    Text(book.title)
                        .font(.system(dense ? .caption : .subheadline, design: .serif, weight: .semibold))
                        .foregroundStyle(fg)
                        .lineLimit(3)
                        .multilineTextAlignment(.leading)

                    if let author = book.author {
                        Text(author)
                            .font(.caption2)
                            .foregroundStyle(fg.opacity(0.72))
                            .lineLimit(1)
                    }
                }
                .padding(.leading, dense ? 10 : 14)
                .padding(.trailing, dense ? 8 : 10)
                .padding(.vertical, dense ? 8 : 10)
            } else {
                Text(book.title.prefix(2))
                    .font(.system(.caption2, design: .serif, weight: .bold))
                    .foregroundStyle(fg.opacity(0.85))
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
    }

    private func loadCoverIfNeeded() async {
        guard let bookID = book.coverBookID else {
            image = nil
            return
        }
        if let cached = CoverImageCache.shared.image(for: bookID) {
            image = cached
            return
        }
        guard let server, let data = await server.coverData(for: bookID), let decoded = UIImage(data: data) else {
            return
        }
        CoverImageCache.shared.store(decoded, for: bookID)
        image = decoded
    }
}

#Preview("莫兰迪封面") {
    let samples: [LibraryBookItem] = [
        .server(ServerBook(id: "1", title: "三体", format: "epub", revisionId: nil, size: nil, author: "刘慈欣", coverPaletteId: "slate"), downloaded: true),
        .server(ServerBook(id: "2", title: "Designing Data-Intensive Applications", format: "epub", revisionId: nil, size: nil, author: "Martin Kleppmann", coverPaletteId: "sage"), downloaded: false),
        .server(ServerBook(id: "3", title: "长安的荔枝", format: "txt", revisionId: nil, size: nil, author: "马伯庸", coverPaletteId: "rose"), downloaded: false),
        .server(ServerBook(id: "4", title: "置身事内", format: "epub", revisionId: nil, size: nil, author: "兰小欢", coverPaletteId: "amber"), downloaded: true),
    ]
    LazyVGrid(columns: [GridItem(.adaptive(minimum: 140), spacing: 16)], spacing: 16) {
        ForEach(samples) { item in
            BookCoverView(book: item, server: nil)
        }
    }
    .padding()
}
