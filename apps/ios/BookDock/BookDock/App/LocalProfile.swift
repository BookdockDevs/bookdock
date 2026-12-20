import Foundation
import ImageIO
import UIKit

/// Lightweight standalone profile used only while signed out.
/// Signing in replaces display with the server account and clears this profile;
/// signing out resets back to the default standalone state.
struct LocalProfile: Codable, Equatable {
    var displayName: String = ""
    var bio: String = ""

    private static let key = "bookdock.local.profile"

    static var avatarFileURL: URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        return base
            .appending(path: "LocalProfile", directoryHint: .isDirectory)
            .appending(component: "avatar.jpg")
    }

    static func load() -> Self {
        guard let data = UserDefaults.standard.data(forKey: key),
              let decoded = try? JSONDecoder().decode(Self.self, from: data) else {
            return Self()
        }
        return decoded
    }

    func save() {
        if let data = try? JSONEncoder().encode(self) {
            UserDefaults.standard.set(data, forKey: Self.key)
        }
    }

    static func reset() {
        UserDefaults.standard.removeObject(forKey: key)
        try? FileManager.default.removeItem(at: avatarFileURL)
    }

    static func loadAvatarImage() -> UIImage? {
        guard let data = try? Data(contentsOf: avatarFileURL) else { return nil }
        return UIImage(data: data)
    }

    static func saveAvatarImageData(_ rawData: Data) throws -> UIImage {
        let compressed = compressToMaxSide(rawData, maxSide: 512)
        guard let image = UIImage(data: compressed) else {
            throw ReaderServiceError.invalidInput
        }
        let dir = avatarFileURL.deletingLastPathComponent()
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        try compressed.write(to: avatarFileURL, options: .atomic)
        return image
    }

    static func removeAvatarImage() {
        try? FileManager.default.removeItem(at: avatarFileURL)
    }

    static func compressToMaxSide(_ rawData: Data, maxSide: CGFloat = 512) -> Data {
        guard let uiImage = UIImage(data: rawData) else { return rawData }
        let size = uiImage.size
        let longest = max(size.width, size.height)
        let targetImage: UIImage
        if longest > maxSide, longest > 0 {
            let scale = maxSide / longest
            let newSize = CGSize(width: max(1, (size.width * scale).rounded()), height: max(1, (size.height * scale).rounded()))
            let format = UIGraphicsImageRendererFormat()
            format.scale = 1
            let renderer = UIGraphicsImageRenderer(size: newSize, format: format)
            targetImage = renderer.image { _ in
                uiImage.draw(in: CGRect(origin: .zero, size: newSize))
            }
        } else {
            targetImage = uiImage
        }
        return targetImage.jpegData(compressionQuality: 0.88) ?? rawData
    }
}
