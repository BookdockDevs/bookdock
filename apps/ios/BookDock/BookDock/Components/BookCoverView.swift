import CryptoKit
import SwiftUI
import UIKit

final class DiskImageCache: @unchecked Sendable {
    static let shared = DiskImageCache()

    private let directory: URL
    private let queue = DispatchQueue(label: "local.bookdock.DiskImageCache", qos: .utility)

    private init() {
        let caches = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        directory = caches.appendingPathComponent("BookDockImages", isDirectory: true)
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    }

    private func fileURL(for key: String) -> URL {
        let digest = SHA256.hash(data: Data(key.utf8))
        let hex = digest.map { String(format: "%02x", $0) }.joined()
        return directory.appendingPathComponent(hex, isDirectory: false)
    }

    func loadImage(for key: String) async -> UIImage? {
        let url = fileURL(for: key)
        return await withCheckedContinuation { continuation in
            queue.async {
                guard let data = try? Data(contentsOf: url), let image = UIImage(data: data) else {
                    continuation.resume(returning: nil)
                    return
                }
                continuation.resume(returning: image)
            }
        }
    }

    func store(_ data: Data, for key: String) {
        let url = fileURL(for: key)
        queue.async {
            try? data.write(to: url, options: .atomic)
        }
    }

    func remove(for key: String) {
        let url = fileURL(for: key)
        queue.async {
            try? FileManager.default.removeItem(at: url)
        }
    }
}

@MainActor
private final class CoverImageCache {
    static let shared = CoverImageCache()
    private let cache: NSCache<NSString, UIImage> = {
        let cache = NSCache<NSString, UIImage>()
        cache.countLimit = 300
        cache.totalCostLimit = 64 * 1024 * 1024
        return cache
    }()
    private var inFlight: [String: Task<UIImage?, Never>] = [:]

    func image(for key: String) -> UIImage? {
        cache.object(forKey: key as NSString)
    }

    func store(_ image: UIImage, for key: String) {
        let cost = Int(image.size.width * image.size.height * image.scale * image.scale * 4)
        cache.setObject(image, forKey: key as NSString, cost: max(cost, 1))
    }

    func load(cacheKey: String, bookID: String, server: BookDockServer, account: ServerAccount, archive: Bool) async -> UIImage? {
        if let cached = image(for: cacheKey) { return cached }
        if let existing = inFlight[cacheKey] { return await existing.value }

        let task = Task<UIImage?, Never> { [weak self] in
            if let diskImage = await DiskImageCache.shared.loadImage(for: cacheKey) {
                self?.store(diskImage, for: cacheKey)
                return diskImage
            }
            guard server.account == account, let data = await server.coverData(for: bookID, archive: archive),
                  server.account == account, let decoded = UIImage(data: data) else {
                return nil
            }
            DiskImageCache.shared.store(data, for: cacheKey)
            self?.store(decoded, for: cacheKey)
            return decoded
        }
        inFlight[cacheKey] = task
        let result = await task.value
        inFlight[cacheKey] = nil
        return result
    }
}

struct BookCoverView: View {
    let book: LibraryBookItem
    let server: BookDockServer?
    var compact = false
    var dense = false
    var displayMode: CoverDisplayMode = .fullBottom
    var paletteOverride: String? = nil
    var archiveCover = false
    var importedCoverURL: URL? = nil
    var cornerRadius: CGFloat? = nil

    @Environment(\.colorScheme) private var colorScheme
    @State private var archiveDeviceCover: (id: UUID, image: UIImage)?
    @State private var loadedCover: (key: String, image: UIImage)?

    private var palette: MorandiPalette {
        MorandiPalette.palette(for: book.paletteSeed, customID: paletteOverride ?? book.customPaletteId)
    }

    private var coverCacheKey: String? {
        guard let bookID = book.coverBookID, let account = server?.account else { return nil }
        let coverKey = book.serverBook?.coverKey ?? ""
        let namespace = archiveCover ? "archive-cover:" : "cover:"
        return namespace + ReadingContent.hash([account.instance.absoluteString, account.id, bookID, coverKey])
    }

    private var archiveDeviceID: UUID? {
        guard archiveCover, case .device(let device, _) = book else { return nil }
        return device.id
    }

    private var displayedImage: UIImage? {
        if let archiveDeviceID, archiveDeviceCover?.id == archiveDeviceID { return archiveDeviceCover?.image }
        guard let coverCacheKey else { return nil }
        if let loadedCover, loadedCover.key == coverCacheKey { return loadedCover.image }
        return CoverImageCache.shared.image(for: coverCacheKey)
    }

    var body: some View {
        let radius: CGFloat = cornerRadius ?? (compact ? 6 : 10)
        let ratio: CGFloat = compact ? (2.0 / 3.0) : displayMode.aspectRatio
        Color.clear
            .aspectRatio(ratio, contentMode: .fit)
            .overlay(alignment: .bottom) {
                if let displayedImage {
                    if displayMode.cropsToFill {
                        GeometryReader { geo in
                            Image(uiImage: displayedImage)
                                .resizable()
                                .scaledToFill()
                                .frame(width: geo.size.width, height: geo.size.height)
                                .clipped()
                        }
                        .clipShape(RoundedRectangle(cornerRadius: radius, style: .continuous))
                        .overlay(
                            RoundedRectangle(cornerRadius: radius, style: .continuous)
                                .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
                        )
                    } else {
                        Image(uiImage: displayedImage)
                            .resizable()
                            .scaledToFit()
                            .clipShape(RoundedRectangle(cornerRadius: radius, style: .continuous))
                            .overlay(
                                RoundedRectangle(cornerRadius: radius, style: .continuous)
                                    .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
                            )
                    }
                } else if let url = importedCoverURL, url.scheme?.lowercased() == "https" {
                    AsyncImage(url: url) { phase in
                        if let image = phase.image {
                            image.resizable().scaledToFit()
                        } else {
                            placeholderCover
                        }
                    }
                    .clipShape(RoundedRectangle(cornerRadius: radius, style: .continuous))
                } else {
                    placeholderCover
                        .clipShape(RoundedRectangle(cornerRadius: radius, style: .continuous))
                        .overlay(
                            RoundedRectangle(cornerRadius: radius, style: .continuous)
                                .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
                        )
                }
            }
            .task(id: archiveDeviceID) {
                guard let id = archiveDeviceID else { return }
                let bytes = await Task.detached(priority: .utility) { try? DeviceLibrary.coverData(id, archive: true) }.value
                guard !Task.isCancelled, let bytes, let image = UIImage(data: bytes) else { return }
                archiveDeviceCover = (id, image)
            }
            .task(id: coverCacheKey) {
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
        guard let bookID = book.coverBookID, let coverCacheKey, let server, let account = server.account else { return }
        guard let image = await CoverImageCache.shared.load(cacheKey: coverCacheKey, bookID: bookID, server: server, account: account, archive: archiveCover),
              !Task.isCancelled, server.account == account else { return }
        loadedCover = (coverCacheKey, image)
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
