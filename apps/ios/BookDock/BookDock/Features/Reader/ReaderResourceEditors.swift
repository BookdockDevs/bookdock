import CryptoKit
import PhotosUI
import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct ReaderImagePicker: View {
    let scope: ReaderThemeResourceScope
    var wallpaper: ReaderImageRef? = nil
    var imageData: (String) async throws -> Data = { _ in throw PublicationError.invalid }
    var onRemove: (() -> Void)? = nil
    let onPick: (ReaderImageRef) -> Void
    @State private var photo: PhotosPickerItem?
    @State private var showingPhotos = false
    @State private var files = false
    @State private var failure: String?

    var body: some View {
        Menu {
            Button {
                photo = nil
                showingPhotos = true
            } label: { Label(bookDockText("照片"), systemImage: "photo") }
            Button { files = true } label: { Label(bookDockText("文件"), systemImage: "folder") }
            if wallpaper != nil, let onRemove {
                Divider()
                Button(role: .destructive) {
                    photo = nil
                    failure = nil
                    onRemove()
                } label: { Label(bookDockText("移除壁纸"), systemImage: "trash") }
            }
        } label: {
            if let wallpaper {
                HStack(spacing: 10) {
                    ReaderWallpaper(id: wallpaper.id, data: wallpaper.data, load: imageData, maxPixelSize: 120)
                        .frame(width: 40, height: 40)
                        .background(Color(.secondarySystemGroupedBackground))
                        .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                        .accessibilityHidden(true)
                    Text(wallpaper.name).lineLimit(1).foregroundStyle(.primary)
                    Spacer(minLength: 8)
                    Label(bookDockText("更换壁纸"), systemImage: "arrow.left.arrow.right")
                        .labelStyle(.iconOnly)
                }
                .contentShape(Rectangle())
            } else {
                Label(bookDockText("选择图片"), systemImage: "photo.badge.plus")
            }
        }
        .photosPicker(isPresented: $showingPhotos, selection: $photo, matching: .images)
        .fileImporter(isPresented: $files, allowedContentTypes: [.image]) { result in
            Task {
                do {
                    let url = try result.get()
                    let image = try await Task.detached {
                        let access = url.startAccessingSecurityScopedResource()
                        defer { if access { url.stopAccessingSecurityScopedResource() } }
                        guard (try url.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0) <= 20 * 1024 * 1024 else { throw PublicationError.size }
                        return try ReaderImageRef.prepare(Data(contentsOf: url), name: url.lastPathComponent)
                    }.value
                    accept(image)
                } catch { failure = error.localizedDescription }
            }
        }
        .task(id: photo) {
            guard let photo else { return }
            do {
                guard let bytes = try await photo.loadTransferable(type: Data.self) else { throw PublicationError.invalid }
                let image = try await Task.detached { try ReaderImageRef.prepare(bytes, name: "photo") }.value
                if !Task.isCancelled { accept(image) }
            } catch { if !Task.isCancelled { failure = error.localizedDescription } }
        }
        if let failure { Text(failure).font(.footnote).foregroundStyle(.red) }
    }

    private func accept(_ image: ReaderImageRef) {
        failure = nil
        onPick(ReaderImageRef(id: scope == .device ? "device-" + image.id : UUID().uuidString.lowercased(), name: image.name, data: image.data))
    }
}

struct ReaderImageRef: Identifiable, Sendable {
    nonisolated static func prepare(_ data: Data, name: String) throws -> Self {
        guard data.count <= 20 * 1024 * 1024 else { throw PublicationError.size }
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let info = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = info[kCGImagePropertyPixelWidth] as? Int, let height = info[kCGImagePropertyPixelHeight] as? Int,
              max(width, height) <= 8192, let identifier = CGImageSourceGetType(source),
              let type = UTType(identifier as String), type.conforms(to: .image) else { throw PublicationError.invalid }
        var bytes = data
        var suffix = type.preferredFilenameExtension ?? "jpg"
        if ![UTType.jpeg, .png, .webP].contains(type) {
            guard let image = UIImage(data: data), let jpeg = image.jpegData(compressionQuality: 0.9),
                  jpeg.count <= 20 * 1024 * 1024 else { throw PublicationError.invalid }
            bytes = jpeg
            suffix = "jpg"
        }
        let base = String((name as NSString).deletingPathExtension.prefix(80))
        let hash = SHA256.hash(data: bytes).map { String(format: "%02x", $0) }.joined()
        return Self(id: hash, name: base + "." + suffix, data: bytes)
    }

    let id: String
    let name: String
    var data: Data? = nil

    nonisolated init(id: String, name: String, data: Data? = nil) {
        self.id = id
        self.name = name
        self.data = data
    }

    init?(_ fields: [String: String]) {
        guard let id = fields["id"] else { return nil }
        self.init(id: id, name: fields["name"] ?? id)
    }
}

enum ReaderThemeResourceScope: String, CaseIterable {
    case device, account, instance
}

extension EnvironmentValues {
    @Entry var canPublishReaderResources = false
}

struct ThemeAvailability: View {
    @Environment(\.canPublishReaderResources) private var owner
    @Binding var scope: ReaderThemeResourceScope
    let builtin: Bool
    var inSection = false
    var withDivider = false

    var body: some View {
        // Never expose instance sharing for local-only (.device) resources.
        if owner && !builtin && scope != .device {
            let toggle = ResourceSharingToggle(isShared: Binding(
                get: { scope == .instance },
                set: { scope = $0 ? .instance : .account }
            ))
            if inSection {
                Section {
                    toggle
                } footer: {
                    Text(bookDockText("开启后，当前服务器的所有成员均可使用。"))
                }
            } else {
                VStack(spacing: 0) {
                    if withDivider { Divider() }
                    toggle
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)
                }
            }
        }
    }
}

struct ReaderResourceKey: Hashable {
    let kind: String
    let id: String
    let scope: ReaderThemeResourceScope
}

struct ReaderThemeSelectionIndex {
    private var sources: [String: [String: ReaderThemeResourceScope]] = [:]

    init(device: String?, account: String?, ownedInstance: String?) {
        for (scope, raw) in [(ReaderThemeResourceScope.instance, ownedInstance), (.account, account), (.device, device)] {
            guard let raw, let library = try? ReadingResources.themeLibraryObject(raw) else { continue }
            for kind in ["themes", "palettes", "css", "highlights"] {
                for item in library[kind] as? [[String: Any]] ?? [] {
                    guard let id = item["id"] as? String else { continue }
                    if (kind == "themes" || kind == "palettes") && ReaderThemeLibraryHelper.builtInPaletteIDs.contains(id) { continue }
                    sources[kind, default: [:]][id] = scope
                }
            }
        }
    }

    func editableScope(_ kind: String, _ id: String) -> ReaderThemeResourceScope? {
        sources[kind]?[id]
    }

    func key(_ kind: String, _ id: String) -> ReaderResourceKey? {
        sources[kind]?[id].map { ReaderResourceKey(kind: kind, id: id, scope: $0) }
    }
}

struct ReaderPaletteDraft: Identifiable {
    var id: String?
    var name: String
    var backgroundHex: String
    var foregroundHex: String
    var accentHex: String
    var scope: ReaderThemeResourceScope
    var outsideHex: String? = nil
    var wallpaper: ReaderImageRef? = nil
    var opacity: Double? = nil
    var blur: Double? = nil

    var newID = UUID().uuidString.lowercased()
    var resourceID: String { id ?? newID }
}

struct ReaderCssCardDraft: Identifiable {
    var id: String?
    var name: String
    var assets: [ReaderImageRef] = []
    var contentCss: String
    var scope: ReaderThemeResourceScope

    var newID = UUID().uuidString.lowercased()
    var resourceID: String { id ?? newID }
}

enum ReaderThemeLibraryHelper {
    static let builtInPaletteIDs: Set<String> = ["paper", "cream", "sepia", "night"]

    static func hexString(from color: Color) -> String {
        let uiColor = UIColor(color)
        var r: CGFloat = 0
        var g: CGFloat = 0
        var b: CGFloat = 0
        var a: CGFloat = 0
        if uiColor.getRed(&r, green: &g, blue: &b, alpha: &a) {
            return String(
                format: "#%02X%02X%02X",
                min(255, max(0, Int((r * 255).rounded()))),
                min(255, max(0, Int((g * 255).rounded()))),
                min(255, max(0, Int((b * 255).rounded())))
            )
        }
        return "#F4F4F4"
    }

    static func color(fromHex hex: String) -> Color? {
        let trimmed = hex.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.count == 7, trimmed.first == "#",
              let value = UInt32(trimmed.dropFirst(), radix: 16) else { return nil }
        return Color(
            red: Double((value >> 16) & 255) / 255.0,
            green: Double((value >> 8) & 255) / 255.0,
            blue: Double(value & 255) / 255.0
        )
    }

    static func findPalette(id: String, in raw: String?) -> ReaderPaletteDraft? {
        guard let object = try? ReadingResources.themeLibraryObject(raw),
              let palettes = object["palettes"] as? [[String: Any]],
              let item = palettes.first(where: { $0["id"] as? String == id }),
              let name = item["name"] as? String else {
            return nil
        }
        let colors = item["colors"] as? [String: Any]
        let bg = (colors?["pageBg"] as? String) ?? (colors?["bg"] as? String) ?? "#F4F4F4"
        let outside = colors?["outsideBg"] as? String ?? colors?["bg"] as? String
        let fg = (colors?["fg"] as? String) ?? "#1C1917"
        let accent = (colors?["primary"] as? String) ?? (colors?["accent"] as? String) ?? "#57534E"
        return ReaderPaletteDraft(
            id: id,
            name: name,
            backgroundHex: bg,
            foregroundHex: fg,
            accentHex: accent,
            scope: .device,
            outsideHex: outside?.caseInsensitiveCompare(bg) == .orderedSame ? nil : outside,
            wallpaper: (item["wallpaperAssetId"] as? String).map { ReaderImageRef(id: $0, name: item["wallpaperFileName"] as? String ?? $0) },
            opacity: item["wallpaperOpacity"] as? Double,
            blur: item["wallpaperBlur"] as? Double
        )
    }

    static func findCssCard(id: String, in raw: String?) -> ReaderCssCardDraft? {
        guard let object = try? ReadingResources.themeLibraryObject(raw),
              let cards = object["css"] as? [[String: Any]],
              let item = cards.first(where: { $0["id"] as? String == id }),
              let name = item["name"] as? String else {
            return nil
        }
        return ReaderCssCardDraft(
            id: id,
            name: name,
            assets: (item["assets"] as? [[String: String]] ?? []).compactMap(ReaderImageRef.init),
            contentCss: item["contentCss"] as? String ?? "",
            scope: .device
        )
    }

    static func cardScope(
        kind: String,
        id: String,
        deviceRaw: String?,
        accountRaw: String?
    ) -> ReaderThemeResourceScope? {
        if (kind == "palettes" || kind == "themes") && builtInPaletteIDs.contains(id) { return nil }
        for (scope, raw) in [(ReaderThemeResourceScope.device, deviceRaw), (.account, accountRaw)] {
            if let library = try? ReadingResources.themeLibraryObject(raw),
               let list = library[kind] as? [[String: Any]], list.contains(where: { $0["id"] as? String == id }) {
                return scope
            }
        }
        return nil
    }

    static func upsert(_ kind: String, id: String?, newID: String, fields: [String: Any], in library: inout [String: Any]) throws {
        var list = library[kind] as? [[String: Any]] ?? []
        if let id, let index = list.firstIndex(where: { $0["id"] as? String == id }) {
            if kind == "highlights" {
                for key in ["style", "groups"] { list[index].removeValue(forKey: key) }
            }
            list[index].merge(fields) { _, value in value }
            if kind == "palettes", fields["wallpaperAssetId"] == nil {
                for key in ["wallpaperAssetId", "wallpaperFileName", "wallpaperOpacity", "wallpaperBlur"] {
                    list[index].removeValue(forKey: key)
                }
            }
        } else {
            if let id, !(["themes", "palettes"].contains(kind) && builtInPaletteIDs.contains(id)) {
                throw ServerError.status(409)
            }
            let newID = id ?? newID
            var entry = fields
            guard !list.contains(where: { $0["id"] as? String == newID }) else { throw ServerError.status(409) }
            entry["id"] = newID
            list.append(entry)
        }
        library[kind] = list
    }

    static func upsertPalette(_ draft: ReaderPaletteDraft, in library: inout [String: Any]) throws {
        let outside = draft.outsideHex ?? draft.backgroundHex
        var entry: [String: Any] = [
            "name": draft.name,
            "colors": ["bg": outside, "outsideBg": outside, "pageBg": draft.backgroundHex,
                       "fg": draft.foregroundHex, "primary": draft.accentHex],
        ]
        if let wallpaper = draft.wallpaper {
            entry["wallpaperAssetId"] = wallpaper.id
            entry["wallpaperFileName"] = wallpaper.name
            entry["wallpaperOpacity"] = draft.opacity
            entry["wallpaperBlur"] = draft.blur
        }
        try upsert("palettes", id: draft.id, newID: draft.newID, fields: entry, in: &library)
    }

    static func upsertCssCard(_ draft: ReaderCssCardDraft, in library: inout [String: Any]) throws {
        try upsert("css", id: draft.id, newID: draft.newID, fields: [
            "name": draft.name, "contentCss": draft.contentCss, "uiCss": "",
            "assets": draft.assets.map { ["id": $0.id, "name": $0.name] },
        ], in: &library)
    }

    @discardableResult
    static func removeCards(_ keys: Set<ReaderResourceKey>, from library: inout [String: Any]) -> (affected: Int, removed: Int) {
        let ids = Dictionary(grouping: keys, by: \.kind).mapValues { Set($0.map(\.id)) }
        for (kind, selected) in ids {
            let items = library[kind] as? [[String: Any]] ?? []
            library[kind] = items.filter { !selected.contains($0["id"] as? String ?? "") }
        }
        let themes = library["themes"] as? [[String: Any]] ?? []
        var affected = 0
        var removed = 0
        library["themes"] = themes.compactMap { theme -> [String: Any]? in
            guard var cards = theme["cards"] as? [String: Any] else { return theme }
            var changed = false
            if let id = cards["paletteId"] as? String, ids["palettes"]?.contains(id) == true {
                cards.removeValue(forKey: "paletteId")
                changed = true
            }
            if let id = cards["cssId"] as? String, ids["css"]?.contains(id) == true {
                cards["cssId"] = NSNull()
                changed = true
            }
            if let highlights = cards["highlightIds"] as? [String], let deleted = ids["highlights"],
               !deleted.isDisjoint(with: highlights) {
                cards["highlightIds"] = highlights.filter { !deleted.contains($0) }
                changed = true
            }
            guard changed else { return theme }
            affected += 1
            guard cards["paletteId"] is String || cards["cssId"] is String ||
                    (cards["highlightIds"] as? [String])?.isEmpty == false else {
                removed += 1
                return nil
            }
            var updated = theme
            updated["cards"] = cards
            return updated
        }
        return (affected, removed)
    }
}

struct ReaderWallpaper: View {
    let id: String
    var data: Data? = nil
    let load: (String) async throws -> Data
    var maxPixelSize = 320
    @State private var image: UIImage?
    @State private var missing = false

    var body: some View {
        GeometryReader { proxy in
            if let image {
                Image(uiImage: image).resizable().scaledToFill()
                    .frame(width: proxy.size.width, height: proxy.size.height).clipped()
            } else if missing {
                Image(systemName: "photo.badge.exclamationmark").accessibilityLabel(bookDockText("图片不可用"))
            }
        }
        .task(id: id) {
            missing = false
            image = nil
            let bytes: Data?
            if let data { bytes = data } else { bytes = try? await load(id) }
            guard !Task.isCancelled else { return }
            let size = maxPixelSize
            let thumbnail = await Task.detached(priority: .utility) { () -> CGImage? in
                guard let bytes, let source = CGImageSourceCreateWithData(bytes as CFData, nil) else { return nil }
                let options: [CFString: Any] = [
                    kCGImageSourceCreateThumbnailFromImageAlways: true,
                    kCGImageSourceCreateThumbnailWithTransform: true,
                    kCGImageSourceThumbnailMaxPixelSize: size,
                    kCGImageSourceShouldCacheImmediately: true,
                ]
                return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
            }.value
            guard !Task.isCancelled else { return }
            image = thumbnail.map { UIImage(cgImage: $0) }
            missing = image == nil
        }
    }
}

struct ReaderPaletteEditorSheet: View {
    let initial: ReaderPaletteDraft
    let onSave: (ReaderPaletteDraft) async throws -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(\.startReaderTrial) private var startTrial
    @State private var scope: ReaderThemeResourceScope
    @State private var name: String
    @State private var wallpaper: ReaderImageRef?
    @State private var opacity: Double
    @State private var blur: Double
    var imageData: (String) async throws -> Data = { _ in throw PublicationError.invalid }
    @State private var backgroundColor: Color
    @State private var foregroundColor: Color
    @State private var accentColorValue: Color
    @State private var saving = false
    @State private var errorMessage: String?

    init(
        initial: ReaderPaletteDraft,
        imageData: @escaping (String) async throws -> Data = { _ in throw PublicationError.invalid },
        onSave: @escaping (ReaderPaletteDraft) async throws -> Void
    ) {
        self.initial = initial
        self.onSave = onSave
        _scope = State(initialValue: initial.scope)
        _name = State(initialValue: initial.name)
        self.imageData = imageData
        _wallpaper = State(initialValue: initial.wallpaper)
        _opacity = State(initialValue: initial.opacity ?? 1)
        _blur = State(initialValue: initial.blur ?? 0)
        _backgroundColor = State(initialValue: ReaderThemeLibraryHelper.color(fromHex: initial.backgroundHex) ?? ReaderAppearance.Palette.paper.swatchColor)
        _foregroundColor = State(initialValue: ReaderThemeLibraryHelper.color(fromHex: initial.foregroundHex) ?? ReaderAppearance.Palette.paper.inkColor)
        _accentColorValue = State(initialValue: ReaderThemeLibraryHelper.color(fromHex: initial.accentHex) ?? .secondary)
    }

    private var canSave: Bool {
        !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !saving
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    VStack(alignment: .leading, spacing: 10) {
                        HStack {
                            Text(bookDockText("第一章 · 科学边界"))
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(accentColorValue)
                            Spacer()
                            Capsule()
                                .fill(accentColorValue.opacity(0.35))
                                .frame(width: 28, height: 3)
                        }
                        Text("窗外的暮色顺着百叶窗缝隙落进房间，茶杯里的热气缓缓升起。")
                            .font(.subheadline)
                            .lineSpacing(4)
                            .foregroundStyle(foregroundColor)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(16)
                    .background {
                        backgroundColor.overlay {
                            if let wallpaper {
                                ReaderWallpaper(id: wallpaper.id, data: wallpaper.data, load: imageData, maxPixelSize: 1200)
                                    .opacity(opacity).blur(radius: blur)
                            }
                        }
                    }
                    .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 16, style: .continuous)
                            .strokeBorder(Color.primary.opacity(0.10), lineWidth: 0.5)
                    )
                    .listRowBackground(backgroundColor)
                    .listRowInsets(EdgeInsets(top: 4, leading: 0, bottom: 4, trailing: 0))
                }

                Section {
                    TextField(bookDockText("配色名称"), text: $name)
                }

                Section {
                    ColorPicker(bookDockText("背景色"), selection: $backgroundColor, supportsOpacity: false)
                    ColorPicker(bookDockText("文字色"), selection: $foregroundColor, supportsOpacity: false)
                    ColorPicker(bookDockText("强调色"), selection: $accentColorValue, supportsOpacity: false)
                } header: {
                    HStack {
                        Text(bookDockText("颜色"))
                        Spacer()
                        Button {
                            applySmartPalette()
                        } label: {
                            Label(bookDockText("智能配色"), systemImage: "wand.and.stars")
                                .font(.caption.weight(.medium))
                                .textCase(nil)
                        }
                    }
                }

                Section(bookDockText("壁纸")) {
                    ReaderImagePicker(scope: scope, wallpaper: wallpaper, imageData: imageData, onRemove: {
                        wallpaper = nil
                    }) { wallpaper = $0 }
                    if wallpaper != nil {
                        wallpaperSlider(bookDockText("不透明度"), value: $opacity, in: 0.1...1, step: 0.01,
                                        display: opacity.formatted(.percent.precision(.fractionLength(0))))
                        wallpaperSlider(bookDockText("模糊"), value: $blur, in: 0...20, step: 1, display: String(Int(blur)))
                    }
                }

                ThemeAvailability(scope: $scope, builtin: ReaderThemeLibraryHelper.builtInPaletteIDs.contains(initial.id ?? ""), inSection: true)

                if let errorMessage {
                    Section {
                        Text(errorMessage)
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }
                }
            }
            .navigationTitle(initial.id == nil ? bookDockText("新建配色") : bookDockText("编辑配色"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) {
                        dismiss()
                    }
                    .disabled(saving)
                }
                ToolbarItem(placement: .primaryAction) {
                    if startTrial != nil {
                        Button(bookDockText("试用")) { save(trial: true) }.disabled(saving)
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("保存")) {
                        save()
                    }
                    .disabled(!canSave)
                }
            }
        }
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
    }

    private func wallpaperSlider(
        _ title: String, value: Binding<Double>, in range: ClosedRange<Double>, step: Double, display: String
    ) -> some View {
        VStack(spacing: 4) {
            LabeledContent(title, value: display)
                .accessibilityHidden(true)
            Slider(value: value, in: range, step: step) { Text(title) }
                .accessibilityValue(Text(display))
        }
        .padding(.vertical, 4)
    }

    private func applySmartPalette() {
        do {
            let smart = try DeviceCatalogStore().smartColors(ReaderThemeLibraryHelper.hexString(from: backgroundColor))
            foregroundColor = smart["fg"].flatMap(ReaderThemeLibraryHelper.color) ?? foregroundColor
            accentColorValue = smart["primary"].flatMap(ReaderThemeLibraryHelper.color) ?? accentColorValue
        } catch { errorMessage = error.localizedDescription }
    }

    private func save(trial: Bool = false) {
        let draft = ReaderPaletteDraft(
            id: initial.id,
            name: name.trimmingCharacters(in: .whitespacesAndNewlines),
            backgroundHex: ReaderThemeLibraryHelper.hexString(from: backgroundColor),
            foregroundHex: ReaderThemeLibraryHelper.hexString(from: foregroundColor),
            accentHex: ReaderThemeLibraryHelper.hexString(from: accentColorValue),
            scope: scope,
            outsideHex: initial.outsideHex, wallpaper: wallpaper, opacity: opacity, blur: blur,
            newID: initial.newID
        )
        if trial, let startTrial {
            do { try startTrial(ReaderTrial(draft: .palette(draft))) }
            catch { errorMessage = error.localizedDescription }
            return
        }
        saving = true
        errorMessage = nil
        Task { @MainActor in
            defer { saving = false }
            do {
                try await onSave(draft)
                dismiss()
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }
}

private final class ReaderCssCodeView: UITextView {
    private static let tokens = try? NSRegularExpression(
        pattern: #"(/\*[\s\S]*?\*/)|("[^"\n]*"|'[^'\n]*')|([-\w]+(?=\s*:))|(#[\da-fA-F]{3,8}\b|\b\d+(?:\.\d+)?(?:px|rem|em|%)?)"#
    )

    func highlight() {
        guard markedTextRange == nil else { return }
        let range = NSRange(location: 0, length: textStorage.length)
        let colors: [UIColor] = [.secondaryLabel, .systemGreen, .systemBlue, .systemPurple]
        textStorage.beginEditing()
        textStorage.addAttribute(.foregroundColor, value: UIColor.label, range: range)
        Self.tokens?.enumerateMatches(in: text, range: range) { match, _, _ in
            guard let match else { return }
            for (index, color) in colors.enumerated() where match.range(at: index + 1).location != NSNotFound {
                self.textStorage.addAttribute(.foregroundColor, value: color, range: match.range)
            }
        }
        textStorage.endEditing()
        setNeedsDisplay()
    }

    override func draw(_ rect: CGRect) {
        super.draw(rect)
        let offset = textContainerInset
        if textStorage.length == 0, let font {
            let leading = offset.left + textContainer.lineFragmentPadding
            let frame = CGRect(x: leading, y: offset.top, width: bounds.width - leading - offset.right, height: bounds.height)
            ("/* 示例:\np {\n  text-indent: 2em;\n}\n*/" as NSString).draw(
                in: frame, withAttributes: [.font: font, .foregroundColor: UIColor.placeholderText]
            )
            return
        }
        let manager = layoutManager
        let glyphs = manager.glyphRange(forBoundingRect: rect.offsetBy(dx: -offset.left, dy: -offset.top), in: textContainer)
        guard glyphs.length > 0 else { return }
        let source = text as NSString
        let numberFont = UIFont.monospacedDigitSystemFont(ofSize: 10, weight: .regular)
        let attributes: [NSAttributedString.Key: Any] = [.font: numberFont, .foregroundColor: UIColor.secondaryLabel]
        var line = 1
        var position = 0
        let first = manager.characterRange(forGlyphRange: glyphs, actualGlyphRange: nil).location
        while position < first {
            position = NSMaxRange(source.lineRange(for: NSRange(location: position, length: 0)))
            line += 1
        }
        manager.enumerateLineFragments(forGlyphRange: glyphs) { _, used, _, range, _ in
            let start = manager.characterIndexForGlyph(at: range.location)
            guard start == 0 || source.character(at: start - 1) == 10 else { return }
            let label = String(line) as NSString
            label.draw(at: CGPoint(x: offset.left - label.size(withAttributes: attributes).width - 3,
                                   y: used.minY + offset.top + 1), withAttributes: attributes)
            line += 1
        }
    }
}

private struct ReaderCssTextView: UIViewRepresentable {
    @Binding var text: String
    @Binding var selection: NSRange
    var findRequest: Int

    final class Coordinator: NSObject, UITextViewDelegate {
        var owner: ReaderCssTextView
        init(_ owner: ReaderCssTextView) { self.owner = owner }
        func textViewDidChange(_ view: UITextView) {
            owner.text = view.text
            (view as? ReaderCssCodeView)?.highlight()
        }
        func textViewDidChangeSelection(_ view: UITextView) { owner.selection = view.selectedRange }
    }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> UITextView {
        let view = ReaderCssCodeView(usingTextLayoutManager: false)
        view.textContainerInset = UIEdgeInsets(top: 8, left: 28, bottom: 8, right: 8)
        view.textContainer.lineFragmentPadding = 0
        view.contentMode = .redraw
        view.backgroundColor = .clear
        view.font = UIFontMetrics(forTextStyle: .footnote).scaledFont(for: .monospacedSystemFont(ofSize: 13, weight: .regular))
        view.adjustsFontForContentSizeCategory = true
        view.autocorrectionType = .no
        view.autocapitalizationType = .none
        view.smartQuotesType = .no
        view.smartDashesType = .no
        view.isFindInteractionEnabled = true
        view.delegate = context.coordinator
        view.accessibilityLabel = bookDockText("自定义 CSS")
        return view
    }

    func updateUIView(_ view: UITextView, context: Context) {
        if context.coordinator.owner.findRequest != findRequest {
            view.findInteraction?.presentFindNavigator(showingReplace: true)
        }
        context.coordinator.owner = self
        guard view.text != text else { return }
        view.delegate = nil
        view.text = text
        (view as? ReaderCssCodeView)?.highlight()
        if NSMaxRange(selection) <= text.utf16.count {
            view.selectedRange = selection
            view.scrollRangeToVisible(selection)
        }
        view.delegate = context.coordinator
    }
}

struct ReaderCssEditorSheet: View {
    let initial: ReaderCssCardDraft
    let onSave: (ReaderCssCardDraft) async throws -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(\.startReaderTrial) private var startTrial
    @State private var scope: ReaderThemeResourceScope
    @State private var name: String
    @State private var assets: [ReaderImageRef]
    private let fonts: [ReaderFontOption]
    private let imageData: (String) async throws -> Data
    @State private var showingImages = false
    @State private var pendingImage: ReaderImageRef?
    @State private var contentCss: String
    @State private var saving = false
    @State private var errorMessage: String?
    @State private var selection = NSRange(location: 0, length: 0)
    @State private var findRequest = 0
    @FocusState private var cssFocused: Bool

    init(
        initial: ReaderCssCardDraft,
        cursor: NSRange? = nil,
        fonts: [ReaderFontOption] = [],
        imageData: @escaping (String) async throws -> Data = { _ in throw PublicationError.invalid },
        onSave: @escaping (ReaderCssCardDraft) async throws -> Void
    ) {
        self.initial = initial
        self.onSave = onSave
        _scope = State(initialValue: initial.scope)
        _name = State(initialValue: initial.name)
        self.fonts = fonts
        self.imageData = imageData
        _assets = State(initialValue: initial.assets)
        _contentCss = State(initialValue: initial.contentCss)
        _selection = State(initialValue: cursor ?? NSRange(location: initial.contentCss.utf16.count, length: 0))
    }

    private var canSave: Bool {
        !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !saving && pendingImage == nil
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                TextField(bookDockText("样式名称"), text: $name)
                    .font(.body)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)

                Divider()

                if let errorMessage {
                    Text(errorMessage)
                        .font(.footnote)
                        .foregroundStyle(.red)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)

                    Divider()
                }

                ReaderCssTextView(text: $contentCss, selection: $selection, findRequest: findRequest)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .focused($cssFocused)

                ThemeAvailability(scope: $scope, builtin: false, withDivider: true)
            }
            .background(Color(.systemBackground))
            .safeAreaInset(edge: .bottom) {
                HStack(spacing: 16) {
                    Button { findRequest += 1 } label: {
                        Label(bookDockText("查找"), systemImage: "magnifyingglass")
                            .frame(minHeight: 44)
                            .contentShape(Rectangle())
                    }
                    .accessibilityLabel(bookDockText("查找和替换"))
                    Spacer(minLength: 0)
                    Button { showingImages = true } label: {
                        Label(String(format: bookDockText("图片 %lld"), assets.count), systemImage: "photo.on.rectangle")
                            .frame(minHeight: 44)
                            .contentShape(Rectangle())
                    }
                    Menu {
                        ForEach(fonts) { font in
                            Menu(font.name) {
                                let value = font.id == "sans-serif" ? "sans-serif" : "\"bd-font:\(font.id)\""
                                Button("font-family: …;") { insert("font-family: \(value);") }
                                Button(bookDockText("仅插入字体值")) { insert(value) }
                            }
                        }
                    } label: {
                        Text(bookDockText("字体"))
                            .frame(minWidth: 44, minHeight: 44)
                            .contentShape(Rectangle())
                    }
                }
                .padding(.horizontal, 16)
                .background(.bar)
            }
            .sheet(isPresented: $showingImages) {
                NavigationStack {
                    List {
                        Section {
                            if assets.count < 32 {
                                ReaderImagePicker(scope: scope) { image in
                                    pendingImage = image
                                }
                                .disabled(pendingImage != nil)
                            }
                        } footer: {
                            Text(bookDockText("每个样式最多使用 32 张图片。"))
                        }
                        ForEach(assets) { image in
                            HStack {
                                ReaderWallpaper(id: image.id, data: image.data, load: imageData)
                                    .frame(width: 56, height: 56).clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                                Text(image.name).lineLimit(2)
                                Spacer()
                                Button(bookDockText("插入")) {
                                    showingImages = false
                                    insert("url(\"bd-asset:\(image.id)\")")
                                }.buttonStyle(.borderless)
                            }
                            .swipeActions(allowsFullSwipe: false) {
                                Button(bookDockText("移除"), role: .destructive) { assets.removeAll { $0.id == image.id } }
                            }
                        }
                    }
                    .navigationTitle(bookDockText("图片"))
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar {
                        ToolbarItem(placement: .confirmationAction) {
                            Button(bookDockText("完成")) { showingImages = false }
                        }
                    }
                }
            }
            .navigationTitle(initial.id == nil ? bookDockText("新建自定义 CSS") : bookDockText("编辑自定义 CSS"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) {
                        dismiss()
                    }
                    .disabled(saving)
                }
                ToolbarItem(placement: .primaryAction) {
                    if startTrial != nil {
                        Button(bookDockText("试用")) { save(trial: true) }.disabled(saving || pendingImage != nil)
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("保存")) {
                        save()
                    }
                    .disabled(!canSave)
                }
                ToolbarItemGroup(placement: .keyboard) {
                    if cssFocused {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 12) {
                                ForEach(["{", "}", ":", ";", "!important"], id: \.self) { snippet in
                                    Button(snippet) {
                                        insert(snippet)
                                    }
                                    .font(.system(.subheadline, design: .monospaced))
                                }
                            }
                        }
                        Spacer()
                        Button {
                            cssFocused = false
                        } label: {
                            Image(systemName: "keyboard.chevron.compact.down")
                        }
                        .accessibilityLabel(bookDockText("收起键盘"))
                    }
                }
            }
        }
        .task(id: pendingImage?.id) {
            if let pendingImage { await addPendingImage(pendingImage) }
        }
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
    }

    private func addPendingImage(_ image: ReaderImageRef) async {
        defer { if !Task.isCancelled { pendingImage = nil } }
        guard let data = image.data else { return }
        for asset in assets {
            if asset.id == image.id { return }
            let existing: Data?
            if let bytes = asset.data { existing = bytes }
            else { existing = try? await imageData(asset.id) }
            if Task.isCancelled { return }
            if await Task.detached(operation: { existing == data }).value,
               assets.contains(where: { $0.id == asset.id }) { return }
        }
        if !Task.isCancelled, assets.count < 32 { assets.append(image) }
    }

    private func insert(_ snippet: String) {
        guard let range = Range(selection, in: contentCss) else { return }
        contentCss.replaceSubrange(range, with: snippet)
        selection = NSRange(location: selection.location + snippet.utf16.count, length: 0)
        cssFocused = true
    }

    private func save(trial: Bool = false) {
        do {
            guard assets.count <= 32 else { errorMessage = bookDockText("每个样式最多使用 32 张图片。"); return }
            if let issue = try DeviceCatalogStore().cssIssues(contentCss, ids: assets.map(\.id)).first {
                errorMessage = "\(issue.line) · \(issue.message)"
                return
            }
        } catch { errorMessage = error.localizedDescription; return }
        let draft = ReaderCssCardDraft(
            id: initial.id,
            name: name.trimmingCharacters(in: .whitespacesAndNewlines),
            assets: assets,
            contentCss: contentCss,
            scope: scope, newID: initial.newID
        )
        if trial, let startTrial {
            do { try startTrial(ReaderTrial(draft: .css(draft), cursor: selection)) }
            catch { errorMessage = error.localizedDescription }
            return
        }
        saving = true
        errorMessage = nil
        Task { @MainActor in
            defer { saving = false }
            do {
                try await onSave(draft)
                dismiss()
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }
}

struct ReaderShareFileSheet: UIViewControllerRepresentable {
    let urls: [URL]

    init(url: URL) { urls = [url] }
    init(urls: [URL]) { self.urls = urls }

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: urls, applicationActivities: nil)
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

#Preview("配色 · 壁纸") {
    ReaderPaletteEditorSheet(
        initial: ReaderPaletteDraft(
            id: nil,
            name: "暖纸",
            backgroundHex: "#F4ECE4",
            foregroundHex: "#2C2622",
            accentHex: "#8A7A5F",
            scope: .device,
            wallpaper: ReaderImageRef(id: "device-preview-wallpaper", name: "wallpaper.png",
                                      data: UIImage(systemName: "photo.fill")?.pngData()),
            opacity: 0.8,
            blur: 4
        ),
        onSave: { _ in }
    )
}

#Preview("CSS Editor") {
    ReaderCssEditorSheet(
        initial: ReaderCssCardDraft(
            id: nil,
            name: "古籍首行",
            contentCss: "p { text-indent: 2em; }",
            scope: .account
        ),
        onSave: { _ in }
    )
}
