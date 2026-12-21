import SwiftUI
import UIKit

@MainActor
final class AccountAvatarCache {
    static let shared = AccountAvatarCache()
    private let cache: NSCache<NSString, UIImage> = {
        let cache = NSCache<NSString, UIImage>()
        cache.countLimit = 80
        cache.totalCostLimit = 24 * 1024 * 1024
        return cache
    }()
    private var inFlight: [String: Task<UIImage?, Never>] = [:]

    func cacheKey(for key: String, account: ServerAccount) -> String {
        "avatar:" + ReadingContent.hash([account.instance.absoluteString, account.id, key])
    }

    func image(for key: String) -> UIImage? {
        cache.object(forKey: key as NSString)
    }

    func store(_ image: UIImage, for key: String) {
        let cost = Int(image.size.width * image.size.height * image.scale * image.scale * 4)
        cache.setObject(image, forKey: key as NSString, cost: max(cost, 1))
    }

    func remove(for key: String) {
        cache.removeObject(forKey: key as NSString)
        DiskImageCache.shared.remove(for: key)
    }

    func load(key: String, server: BookDockServer) async -> UIImage? {
        guard let account = server.account else { return nil }
        let scopedKey = cacheKey(for: key, account: account)
        if let cached = image(for: scopedKey) { return cached }
        if let existing = inFlight[scopedKey] { return await existing.value }

        let task = Task<UIImage?, Never> { [weak self] in
            if let diskImage = await DiskImageCache.shared.loadImage(for: scopedKey) {
                self?.store(diskImage, for: scopedKey)
                return diskImage
            }
            guard server.account == account, let data = try? await server.avatarData(key: key),
                  server.account == account,
                  let decoded = await DiskImageCache.decodeThumbnailAsync(data: data, maxPixelSize: 256) else {
                return nil
            }
            DiskImageCache.shared.store(data, for: scopedKey)
            self?.store(decoded, for: scopedKey)
            return decoded
        }
        inFlight[scopedKey] = task
        let result = await task.value
        inFlight[scopedKey] = nil
        return result
    }
}

struct UserAvatarView: View {
    let avatarKey: String?
    var name: String = ""
    let server: BookDockServer?
    var size: CGFloat = 40
    var overrideImage: UIImage? = nil

    @State private var loadedAvatar: (key: String, image: UIImage)?

    private var cacheKey: String? {
        guard let avatarKey, !avatarKey.isEmpty, let account = server?.account else { return nil }
        return AccountAvatarCache.shared.cacheKey(for: avatarKey, account: account)
    }

    private var displayedImage: UIImage? {
        if let overrideImage { return overrideImage }
        guard let cacheKey else { return nil }
        if let loadedAvatar, loadedAvatar.key == cacheKey { return loadedAvatar.image }
        return AccountAvatarCache.shared.image(for: cacheKey)
    }

    private var initialCharacter: String? {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let first = trimmed.first else { return nil }
        return String(first).uppercased()
    }

    var body: some View {
        Group {
            if let displayedImage {
                Image(uiImage: displayedImage)
                    .resizable()
                    .scaledToFill()
            } else if let initial = initialCharacter {
                ZStack {
                    Color(.tertiarySystemFill)
                    Text(initial)
                        .font(.system(size: max(11, size * 0.42), weight: .semibold))
                        .foregroundStyle(.secondary)
                }
            } else {
                Image(systemName: "person.crop.circle.fill")
                    .resizable()
                    .scaledToFit()
                    .foregroundStyle(.secondary.opacity(0.6))
            }
        }
        .frame(width: size, height: size)
        .clipShape(Circle())
        .task(id: cacheKey) {
            guard overrideImage == nil, let avatarKey, !avatarKey.isEmpty, let server, let cacheKey,
                  let image = await AccountAvatarCache.shared.load(key: avatarKey, server: server),
                  !Task.isCancelled, self.cacheKey == cacheKey else { return }
            loadedAvatar = (cacheKey, image)
        }
    }
}

typealias AccountAvatarView = UserAvatarView
