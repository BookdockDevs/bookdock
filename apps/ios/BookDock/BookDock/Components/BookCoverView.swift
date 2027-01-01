import CryptoKit
import ImageIO
import SwiftUI
import UIKit

/// Server cover derivative tiers (width caps in pixels), mirroring
/// `COVER_TIER_WIDTH` in apps/server/src/lib/cover.ts. Cover responses are
/// cached as immutable, so a tier's pixels never change in place.
enum CoverTier: String {
    case small
    case medium
    case large

    var width: CGFloat {
        switch self {
        case .small: return 240
        case .medium: return 480
        case .large: return 960
        }
    }

    /// Longest-edge decode bound for a 2:3 portrait cover at this tier width.
    var maxPixelSize: CGFloat { width * 1.5 }

    /// Older servers ignore unknown `size` tiers and answer with the medium
    /// derivative. Refuse to persist those bytes under a larger tier's disk key,
    /// otherwise the low-resolution copy would outlive a server upgrade because
    /// the cache key only tracks the cover version.
    func acceptsServerImageWidth(_ pixelWidth: Int) -> Bool {
        guard self == .large else { return true }
        return pixelWidth > Int(CoverTier.medium.width)
    }
}

final class DiskImageCache: @unchecked Sendable {
    static let shared = DiskImageCache()

    private static let maxDiskBytes: Int64 = 150 * 1024 * 1024
    private static let maxDiskFiles = 1_500
    private let directory: URL
    private let queue = DispatchQueue(label: "local.bookdock.DiskImageCache", qos: .utility)
    private var writesSincePrune = 0

    private init() {
        let caches = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        directory = caches.appendingPathComponent("BookDockImages", isDirectory: true)
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    }

    nonisolated static func decodeThumbnail(data: Data, maxPixelSize: CGFloat = 540) -> UIImage? {
        guard !data.isEmpty else { return nil }
        let options: [CFString: Any] = [kCGImageSourceShouldCache: false]
        guard let source = CGImageSourceCreateWithData(data as CFData, options as CFDictionary) else {
            return UIImage(data: data)?.preparingForDisplay()
        }
        let thumbOptions: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: maxPixelSize,
        ]
        if let cgImage = CGImageSourceCreateThumbnailAtIndex(source, 0, thumbOptions as CFDictionary) {
            return UIImage(cgImage: cgImage)
        }
        return UIImage(data: data)?.preparingForDisplay()
    }

    nonisolated static func decodeThumbnailAsync(data: Data, maxPixelSize: CGFloat = 540) async -> UIImage? {
        guard !data.isEmpty else { return nil }
        return await Task.detached(priority: .userInitiated) {
            Self.decodeThumbnail(data: data, maxPixelSize: maxPixelSize)
        }.value
    }

    private func fileURL(for key: String) -> URL {
        let digest = SHA256.hash(data: Data(key.utf8))
        let hex = digest.map { String(format: "%02x", $0) }.joined()
        return directory.appendingPathComponent(hex, isDirectory: false)
    }

    func loadImage(for key: String, fallbackKey: String? = nil, maxPixelSize: CGFloat = 540) async -> UIImage? {
        let url = fileURL(for: key)
        let candidates = [url] + (fallbackKey.map { [fileURL(for: $0)] } ?? [])
        return await withCheckedContinuation { continuation in
            queue.async {
                for candidate in candidates {
                    guard let data = try? Data(contentsOf: candidate),
                          let image = Self.decodeThumbnail(data: data, maxPixelSize: maxPixelSize) else { continue }
                    try? FileManager.default.setAttributes([.modificationDate: Date()], ofItemAtPath: candidate.path)
                    if candidate != url {
                        self.store(data, for: key)
                    }
                    continuation.resume(returning: image)
                    return
                }
                continuation.resume(returning: nil)
            }
        }
    }

    func store(_ data: Data, for key: String) {
        let url = fileURL(for: key)
        queue.async { [weak self] in
            try? data.write(to: url, options: .atomic)
            guard let self else { return }
            self.writesSincePrune += 1
            if self.writesSincePrune >= 50 {
                self.writesSincePrune = 0
                self.pruneIfNeeded()
            }
        }
    }

    func remove(for key: String) {
        let url = fileURL(for: key)
        queue.async {
            try? FileManager.default.removeItem(at: url)
        }
    }

    private func pruneIfNeeded() {
        let keys: Set<URLResourceKey> = [.fileSizeKey, .contentModificationDateKey]
        guard let urls = try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: Array(keys)) else {
            return
        }
        var totalBytes: Int64 = 0
        var entries: [(url: URL, size: Int64, modified: Date)] = []
        entries.reserveCapacity(urls.count)
        for url in urls {
            guard let values = try? url.resourceValues(forKeys: keys) else { continue }
            let size = Int64(values.fileSize ?? 0)
            totalBytes += size
            entries.append((url, size, values.contentModificationDate ?? .distantPast))
        }
        guard totalBytes > Self.maxDiskBytes || entries.count > Self.maxDiskFiles else { return }
        entries.sort { $0.modified < $1.modified }
        var remainingCount = entries.count
        for entry in entries {
            guard totalBytes > Self.maxDiskBytes || remainingCount > Self.maxDiskFiles else { break }
            try? FileManager.default.removeItem(at: entry.url)
            totalBytes -= entry.size
            remainingCount -= 1
        }
    }
}

@MainActor
final class CoverImageCache {
    static let shared = CoverImageCache()

    nonisolated enum LoadResult: Sendable {
        case image(UIImage)
        case unavailable
        case failed
    }

    private struct InFlightEntry {
        let id = UUID()
        let task: Task<LoadResult, Never>
        var waiters: Int
    }

    private let cache: NSCache<NSString, UIImage> = {
        let cache = NSCache<NSString, UIImage>()
        cache.countLimit = 300
        cache.totalCostLimit = 64 * 1024 * 1024
        return cache
    }()
    private var inFlight: [String: InFlightEntry] = [:]

    func memoryKey(for cacheKey: String, maxPixelSize: CGFloat) -> String {
        "\(cacheKey)@\(Int(maxPixelSize))"
    }

    func image(for cacheKey: String, maxPixelSize: CGFloat = 540) -> UIImage? {
        cache.object(forKey: memoryKey(for: cacheKey, maxPixelSize: maxPixelSize) as NSString)
    }

    func store(_ image: UIImage, for cacheKey: String, maxPixelSize: CGFloat = 540) {
        let cost = Int(image.size.width * image.size.height * image.scale * image.scale * 4)
        cache.setObject(image, forKey: memoryKey(for: cacheKey, maxPixelSize: maxPixelSize) as NSString, cost: max(cost, 1))
    }

    func cancelAll() {
        let pending = inFlight.values
        inFlight.removeAll()
        for entry in pending {
            entry.task.cancel()
        }
    }

    func load(cacheKey: String, fallbackKey: String?, bookID: String, server: BookDockServer, account: ServerAccount,
              archive: Bool, tier: CoverTier, maxPixelSize: CGFloat) async -> LoadResult {
        if let cached = image(for: cacheKey, maxPixelSize: maxPixelSize) { return .image(cached) }
        let flightKey = memoryKey(for: cacheKey, maxPixelSize: maxPixelSize)

        let entryID: UUID
        let task: Task<LoadResult, Never>
        if var existing = inFlight[flightKey] {
            existing.waiters += 1
            inFlight[flightKey] = existing
            entryID = existing.id
            task = existing.task
        } else {
            let newTask = Task<LoadResult, Never> { [weak self] in
                if let diskImage = await DiskImageCache.shared.loadImage(for: cacheKey, fallbackKey: fallbackKey, maxPixelSize: maxPixelSize) {
                    guard !Task.isCancelled, server.account == account else { return .failed }
                    self?.store(diskImage, for: cacheKey, maxPixelSize: maxPixelSize)
                    return .image(diskImage)
                }
                guard !Task.isCancelled, server.account == account else { return .failed }
                let data: Data?
                do {
                    data = try await server.fetchCoverData(for: bookID, archive: archive, tier: tier)
                } catch {
                    return .failed
                }
                guard !Task.isCancelled, server.account == account else { return .failed }
                guard let data else { return .unavailable }
                let decoded = await Task.detached(priority: .utility) {
                    DiskImageCache.decodeThumbnail(data: data, maxPixelSize: maxPixelSize)
                }.value
                guard !Task.isCancelled, server.account == account, let decoded else { return .failed }
                if tier.acceptsServerImageWidth(decoded.cgImage?.width ?? 0) {
                    DiskImageCache.shared.store(data, for: cacheKey)
                }
                self?.store(decoded, for: cacheKey, maxPixelSize: maxPixelSize)
                return .image(decoded)
            }
            let entry = InFlightEntry(task: newTask, waiters: 1)
            entryID = entry.id
            task = newTask
            inFlight[flightKey] = entry
        }

        let result = await withTaskCancellationHandler {
            await task.value
        } onCancel: {
            Task { @MainActor [weak self] in
                self?.releaseWaiter(for: flightKey, id: entryID)
            }
        }
        if inFlight[flightKey]?.id == entryID { inFlight[flightKey] = nil }
        return result
    }

    private func releaseWaiter(for cacheKey: String, id: UUID) {
        guard var entry = inFlight[cacheKey], entry.id == id else { return }
        entry.waiters -= 1
        if entry.waiters <= 0 {
            inFlight[cacheKey] = nil
            entry.task.cancel()
        } else {
            inFlight[cacheKey] = entry
        }
    }
}

/// Extracts a representative, non-neutral accent color from a cover thumbnail off the main actor.
/// Results are cached by cover key so detail views render consistent tints without repeated sampling.
final class CoverDominantColorExtractor: @unchecked Sendable {
    static let shared = CoverDominantColorExtractor()
    private let cache = NSCache<NSString, UIColor>()

    private init() {
        cache.countLimit = 128
    }

    func cachedColor(for key: String) -> UIColor? {
        cache.object(forKey: key as NSString)
    }

    func extract(from image: UIImage, cacheKey: String) async -> UIColor? {
        if let cached = cache.object(forKey: cacheKey as NSString) {
            return cached
        }
        let color = await Task.detached(priority: .utility) {
            Self.dominantColor(in: image)
        }.value
        if let color {
            cache.setObject(color, forKey: cacheKey as NSString)
        }
        return color
    }

    nonisolated static func dominantColor(in image: UIImage) -> UIColor? {
        guard let cgImage = image.cgImage else { return nil }
        let sampleSize = 24
        let bytesPerPixel = 4
        let bytesPerRow = sampleSize * bytesPerPixel
        var raw = [UInt8](repeating: 0, count: sampleSize * bytesPerRow)
        let drewSample = raw.withUnsafeMutableBytes { pixels in
            guard let context = CGContext(
                data: pixels.baseAddress,
                width: sampleSize,
                height: sampleSize,
                bitsPerComponent: 8,
                bytesPerRow: bytesPerRow,
                space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
            ) else {
                return false
            }
            context.interpolationQuality = .low
            context.draw(cgImage, in: CGRect(x: 0, y: 0, width: sampleSize, height: sampleSize))
            return true
        }
        guard drewSample else { return nil }

        // Group saturated pixels into 12 hue buckets so the expressive cover tone wins over white/dark margins.
        let bucketCount = 12
        var weights = [CGFloat](repeating: 0, count: bucketCount)
        var rSums = [CGFloat](repeating: 0, count: bucketCount)
        var gSums = [CGFloat](repeating: 0, count: bucketCount)
        var bSums = [CGFloat](repeating: 0, count: bucketCount)

        for index in stride(from: 0, to: raw.count, by: 4) {
            let alpha = CGFloat(raw[index + 3]) / 255.0
            guard alpha > 0.6 else { continue }
            let r = CGFloat(raw[index]) / 255.0
            let g = CGFloat(raw[index + 1]) / 255.0
            let b = CGFloat(raw[index + 2]) / 255.0

            var hue: CGFloat = 0
            var sat: CGFloat = 0
            var bri: CGFloat = 0
            UIColor(red: r, green: g, blue: b, alpha: 1).getHue(&hue, saturation: &sat, brightness: &bri, alpha: nil)

            guard sat >= 0.16, bri >= 0.10, bri <= 0.94 else { continue }
            let midLightness = 1.0 - abs(bri - 0.48) * 1.15
            let weight = sat * max(0.25, midLightness)
            let bucket = min(bucketCount - 1, Int(hue * CGFloat(bucketCount)))
            weights[bucket] += weight
            rSums[bucket] += r * weight
            gSums[bucket] += g * weight
            bSums[bucket] += b * weight
        }

        guard let bestIndex = weights.indices.max(by: { weights[$0] < weights[$1] }),
              weights[bestIndex] > 0.8 else {
            return nil
        }

        let w = weights[bestIndex]
        return UIColor(red: rSums[bestIndex] / w, green: gSums[bestIndex] / w, blue: bSums[bestIndex] / w, alpha: 1)
    }

    static func ambientColor(from base: UIColor, colorScheme: ColorScheme) -> Color {
        var h: CGFloat = 0, s: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        base.getHue(&h, saturation: &s, brightness: &b, alpha: &a)
        if colorScheme == .dark {
            return Color(hue: h, saturation: min(s * 0.62, 0.46), brightness: min(max(b * 0.42, 0.22), 0.36))
        }
        return Color(hue: h, saturation: min(s * 0.40, 0.28), brightness: 0.96)
    }

    static func buttonAccent(from base: UIColor, colorScheme: ColorScheme) -> (background: Color, foreground: Color) {
        var h: CGFloat = 0, s: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        base.getHue(&h, saturation: &s, brightness: &b, alpha: &a)
        if colorScheme == .dark {
            let tunedSat = min(max(s * 0.68, 0.25), 0.52)
            let tunedBri = min(max(b, 0.74), 0.88)
            return (Color(hue: h, saturation: tunedSat, brightness: tunedBri), Color.black.opacity(0.92))
        }
        // Keep warm reds/oranges vibrant enough to read as crimson/terracotta instead of muddy brown.
        let tunedSat = min(max(s * 0.90, 0.32), 0.72)
        let tunedBri = min(max(b * 0.88, 0.36), 0.56)
        return (Color(hue: h, saturation: tunedSat, brightness: tunedBri), .white)
    }
}

struct BookCoverArtworkBoundsKey: PreferenceKey {
    static var defaultValue: Anchor<CGRect>? { nil }

    static func reduce(value: inout Anchor<CGRect>?, nextValue: () -> Anchor<CGRect>?) {
        value = value ?? nextValue()
    }
}

struct BookCoverView: View {
    static let badgeSize: CGFloat = 24
    static let badgeInset: CGFloat = 5

    let book: LibraryBookItem
    let server: BookDockServer?
    var compact = false
    var dense = false
    /// Explicit tier for surfaces whose display size is not encoded by `compact`/`dense`.
    var tier: CoverTier? = nil
    var showsCompactPlaceholder = false
    var heroPlaceholder = false
    var naturalAspectInFullMode = false
    var displayMode: CoverDisplayMode = .fullBottom
    var paletteOverride: String? = nil
    var archiveCover = false
    var importedCoverURL: URL? = nil
    var cornerRadius: CGFloat? = nil
    var contentAlignment: Alignment = .bottom
    var showsPinnedBadge = false
    var showsHiddenBadge = false
    var onResolvedImage: ((UIImage?) -> Void)? = nil

    @Environment(\.colorScheme) private var colorScheme
    @State private var deviceCover: (bookID: UUID, archive: Bool, image: UIImage)?
    @State private var deviceCoverUpdate = 0
    @State private var loadedCover: (scope: ServerCoverScope, key: String, image: UIImage)?

    private nonisolated struct DeviceCoverRequest: Equatable, Sendable {
        let bookID: UUID
        let archive: Bool
        let maxPixelSize: CGFloat
        let update: Int
    }

    private struct ServerCoverScope: Equatable {
        let account: ServerAccount
        let bookID: String
        let revisionID: String?
        let libraryID: String?
        let archive: Bool
    }

    private struct ServerCoverRequest {
        let scope: ServerCoverScope
        let cacheKey: String
        let legacyCacheKey: String?
        let sizedKey: String
    }

    private var palette: MorandiPalette {
        MorandiPalette.palette(for: book.paletteSeed, customID: paletteOverride ?? book.customPaletteId)
    }

    private var serverCoverRequest: ServerCoverRequest? {
        guard let book = book.serverBook, let coverKey = book.coverKey, let account = server?.account else { return nil }
        let scope = ServerCoverScope(account: account, bookID: book.id, revisionID: book.revisionId,
                                     libraryID: book.sharedLibraryId, archive: archiveCover)
        let namespace = archiveCover ? "archive-cover:" : "cover:"
        let keyParts = [account.instance.absoluteString, account.id, book.id]
        // Match the catalog changes feed's representation of a storage key.
        let version = book.coverVersion ?? Data(SHA256.hash(data: Data(coverKey.utf8))).base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
        let tierComponent: [String] = coverTier == .medium ? [] : [coverTier.rawValue]
        let key = namespace + ReadingContent.hash(keyParts + [version] + tierComponent)
        // The legacy fallback holds medium-tier bytes, so only medium requests may read it.
        let legacyKey = book.coverVersion == nil && coverTier == .medium ? namespace + ReadingContent.hash(keyParts + [coverKey]) : nil
        return ServerCoverRequest(scope: scope, cacheKey: key, legacyCacheKey: legacyKey,
                                  sizedKey: CoverImageCache.shared.memoryKey(for: key, maxPixelSize: targetPixelSize))
    }

    private var deviceCoverRequest: DeviceCoverRequest? {
        guard case .device(let device, _) = book else { return nil }
        return DeviceCoverRequest(bookID: device.id, archive: archiveCover, maxPixelSize: targetPixelSize, update: deviceCoverUpdate)
    }

    private var coverTier: CoverTier {
        tier ?? (compact ? .small : (dense ? .medium : .large))
    }

    private var targetPixelSize: CGFloat {
        coverTier.maxPixelSize
    }

    private func displayedImage(for request: ServerCoverRequest?) -> UIImage? {
        if let deviceCoverRequest {
            guard let deviceCover,
                  deviceCover.bookID == deviceCoverRequest.bookID,
                  deviceCover.archive == deviceCoverRequest.archive else { return nil }
            return deviceCover.image
        }
        guard let request else { return nil }
        if let loadedCover, loadedCover.key == request.sizedKey { return loadedCover.image }
        if let cached = CoverImageCache.shared.image(for: request.cacheKey, maxPixelSize: targetPixelSize) { return cached }
        return loadedCover?.scope == request.scope ? loadedCover?.image : nil
    }

    private func bookShape(cornerOverride: CGFloat? = nil) -> UnevenRoundedRectangle {
        if let cornerOverride {
            return UnevenRoundedRectangle(
                topLeadingRadius: cornerOverride,
                bottomLeadingRadius: cornerOverride,
                bottomTrailingRadius: cornerOverride,
                topTrailingRadius: cornerOverride,
                style: .continuous
            )
        }
        let spineRadius: CGFloat = compact ? 1.0 : 1.5
        let edgeRadius: CGFloat = compact ? 2.5 : (dense ? 3.5 : 4.0)
        return UnevenRoundedRectangle(
            topLeadingRadius: spineRadius,
            bottomLeadingRadius: spineRadius,
            bottomTrailingRadius: edgeRadius,
            topTrailingRadius: edgeRadius,
            style: .continuous
        )
    }

    var body: some View {
        let shape = bookShape(cornerOverride: cornerRadius)
        let serverCoverRequest = serverCoverRequest
        let image = displayedImage(for: serverCoverRequest)
        let ratio: CGFloat = {
            if naturalAspectInFullMode, !displayMode.cropsToFill,
               let image, image.size.height > 0 {
                return min(max(image.size.width / image.size.height, 0.52), 1.4)
            }
            return displayMode.aspectRatio
        }()
        Color.clear
            .aspectRatio(ratio, contentMode: .fit)
            .overlay(alignment: contentAlignment) {
                coverArtwork(image)
                    .overlay { bookSpineOverlay }
                    .clipShape(shape)
                    .overlay(bookEdgeBorder(shape: shape))
                    .overlay(alignment: .topTrailing) {
                        if showsPinnedBadge {
                            coverBadge("pin")
                        }
                    }
                    .overlay(alignment: .bottomTrailing) {
                        if showsHiddenBadge {
                            coverBadge("eye.slash")
                        }
                    }
                    .anchorPreference(key: BookCoverArtworkBoundsKey.self, value: .bounds) { $0 }
            }
            .onReceive(NotificationCenter.default.publisher(for: DeviceLibrary.coverDidChange)) { notification in
                guard let request = deviceCoverRequest, notification.object as? UUID == request.bookID else { return }
                deviceCoverUpdate &+= 1
            }
            .task(id: deviceCoverRequest) {
                guard let request = deviceCoverRequest else { return }
                let result = await Task.detached(priority: .utility) { () throws -> UIImage? in
                    guard let bytes = try DeviceLibrary.coverData(request.bookID, archive: request.archive) else { return nil }
                    guard let image = DiskImageCache.decodeThumbnail(data: bytes, maxPixelSize: request.maxPixelSize) else {
                        throw CocoaError(.fileReadCorruptFile)
                    }
                    return image
                }.result
                guard !Task.isCancelled, case .success(let image) = result else { return }
                deviceCover = image.map { (request.bookID, request.archive, $0) }
                onResolvedImage?(image)
            }
            .task(id: serverCoverRequest?.sizedKey) {
                guard deviceCoverRequest == nil else { return }
                await loadCoverIfNeeded(serverCoverRequest)
            }
    }

    private func coverBadge(_ symbol: String) -> some View {
        Image(systemName: symbol)
            .font(.system(size: 13, weight: .medium))
            .foregroundStyle(.white)
            .frame(width: Self.badgeSize, height: Self.badgeSize)
            .background(.black.opacity(0.45), in: Circle())
            .background(.ultraThinMaterial, in: Circle())
            .padding(Self.badgeInset)
            .accessibilityHidden(true)
            .allowsHitTesting(false)
    }

    @ViewBuilder
    private func coverArtwork(_ displayedImage: UIImage?) -> some View {
        if let displayedImage {
            if displayMode.cropsToFill {
                GeometryReader { geo in
                    Image(uiImage: displayedImage)
                        .resizable()
                        .scaledToFill()
                        .frame(width: geo.size.width, height: geo.size.height)
                        .clipped()
                }
            } else {
                Image(uiImage: displayedImage)
                    .resizable()
                    .scaledToFit()
            }
        } else if let url = importedCoverURL, url.scheme?.lowercased() == "https" {
            AsyncImage(url: url) { phase in
                if let image = phase.image {
                    image.resizable().scaledToFit()
                } else {
                    placeholderCover
                }
            }
        } else {
            placeholderCover
        }
    }

    private var bookSpineOverlay: some View {
        LinearGradient(
            stops: [
                .init(color: .black.opacity(0.04), location: 0.00),
                .init(color: .white.opacity(0.06), location: 0.014),
                .init(color: .black.opacity(0.08), location: 0.032),
                .init(color: .white.opacity(0.05), location: 0.050),
                .init(color: .clear, location: 0.085),
            ],
            startPoint: .leading,
            endPoint: .trailing
        )
        .allowsHitTesting(false)
    }

    private func bookEdgeBorder(shape: UnevenRoundedRectangle) -> some View {
        shape
            .strokeBorder(Color.black.opacity(colorScheme == .dark ? 0.18 : 0.04), lineWidth: 0.5)
            .allowsHitTesting(false)
    }

    private var placeholderCover: some View {
        let bg = palette.background(for: colorScheme)
        let fg = palette.foreground(for: colorScheme)
        return ZStack(alignment: .leading) {
            bg

            if heroPlaceholder {
                // Clothbound centered edition style aligned with Web for hero gallery scale.
                LinearGradient(
                    colors: [
                        Color.white.opacity(colorScheme == .dark ? 0.05 : 0.16),
                        .clear,
                        Color.black.opacity(colorScheme == .dark ? 0.20 : 0.08),
                    ],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )

                RoundedRectangle(cornerRadius: 4, style: .continuous)
                    .strokeBorder(fg.opacity(0.10), lineWidth: 0.75)
                    .padding(.leading, 22)
                    .padding(.trailing, 18)
                    .padding(.vertical, 20)

                VStack(spacing: 14) {
                    Spacer(minLength: 24)

                    Text(book.title)
                        .font(.system(size: 24, weight: .medium, design: .serif))
                        .tracking(0.8)
                        .lineSpacing(6)
                        .foregroundStyle(fg)
                        .multilineTextAlignment(.center)
                        .lineLimit(4)
                        .minimumScaleFactor(0.75)
                        .padding(.horizontal, 28)

                    Rectangle()
                        .fill(fg.opacity(0.22))
                        .frame(width: 24, height: 0.75)

                    Spacer(minLength: 16)

                    Text(book.format.uppercased())
                        .font(.system(size: 10, weight: .medium, design: .monospaced))
                        .tracking(2.4)
                        .foregroundStyle(fg.opacity(0.40))
                        .padding(.bottom, 30)
                }
                .padding(.leading, 6)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if !compact && !showsCompactPlaceholder {
                VStack(alignment: .leading, spacing: dense ? 4 : 6) {
                    Text(book.format.uppercased())
                        .font(.system(size: dense ? 8 : 9, weight: .semibold, design: .rounded))
                        .padding(.horizontal, dense ? 5 : 6)
                        .padding(.vertical, dense ? 1.5 : 2)
                        .background(fg.opacity(0.12), in: Capsule())
                        .foregroundStyle(fg.opacity(0.85))

                    Spacer(minLength: 4)

                    Text(book.title)
                        .font(.system(dense ? .caption2 : .subheadline, design: .serif, weight: .semibold))
                        .foregroundStyle(fg)
                        .lineLimit(3)
                        .multilineTextAlignment(.leading)

                    if let author = book.author {
                        Text(author)
                            .font(.system(size: dense ? 9 : 11))
                            .foregroundStyle(fg.opacity(0.72))
                            .lineLimit(1)
                    }
                }
                .padding(.leading, dense ? 12 : 16)
                .padding(.trailing, dense ? 6 : 10)
                .padding(.vertical, dense ? 8 : 12)
            } else {
                Text(book.title.prefix(2))
                    .font(.system(compact ? .caption2 : .caption, design: .serif, weight: .bold))
                    .foregroundStyle(fg.opacity(0.85))
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
    }

    private func loadCoverIfNeeded(_ request: ServerCoverRequest?) async {
        guard !Task.isCancelled else { return }
        guard let request, let server else {
            loadedCover = nil
            onResolvedImage?(nil)
            return
        }
        if loadedCover?.scope != request.scope { loadedCover = nil }
        let scope = request.scope
        if let loadedCover, loadedCover.key == request.sizedKey {
            onResolvedImage?(loadedCover.image)
            return
        }
        let result = await CoverImageCache.shared.load(
            cacheKey: request.cacheKey, fallbackKey: request.legacyCacheKey, bookID: scope.bookID,
            server: server, account: scope.account, archive: scope.archive, tier: coverTier, maxPixelSize: targetPixelSize
        )
        guard !Task.isCancelled, server.account == scope.account else { return }
        switch result {
        case .image(let image):
            loadedCover = (scope, request.sizedKey, image)
            onResolvedImage?(image)
        case .unavailable:
            loadedCover = nil
            onResolvedImage?(nil)
        case .failed:
            onResolvedImage?(loadedCover?.image)
        }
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
