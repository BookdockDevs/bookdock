import SwiftUI
import UIKit

enum ReaderThemeResourceScope: String, CaseIterable, Identifiable {
    case device
    case account

    var id: String { rawValue }

    var label: String {
        switch self {
        case .device: return bookDockText("本机")
        case .account: return bookDockText("账号")
        }
    }
}

struct ReaderPaletteDraft: Identifiable {
    let id: String?
    var name: String
    var backgroundHex: String
    var foregroundHex: String
    var accentHex: String
    var scope: ReaderThemeResourceScope

    var previewID: String { id ?? "new" }
}

struct ReaderCssCardDraft: Identifiable {
    let id: String?
    var name: String
    var contentCss: String
    var scope: ReaderThemeResourceScope

    var previewID: String { id ?? "new" }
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
        guard !builtInPaletteIDs.contains(id),
              let object = try? ReadingResources.themeLibraryObject(raw),
              let palettes = object["palettes"] as? [[String: Any]],
              let item = palettes.first(where: { $0["id"] as? String == id }),
              let name = item["name"] as? String else {
            return nil
        }
        let colors = item["colors"] as? [String: Any]
        let bg = (colors?["pageBg"] as? String) ?? (colors?["bg"] as? String) ?? "#F4F4F4"
        let fg = (colors?["fg"] as? String) ?? "#1C1917"
        let accent = (colors?["primary"] as? String) ?? (colors?["accent"] as? String) ?? "#57534E"
        return ReaderPaletteDraft(
            id: id,
            name: name,
            backgroundHex: bg,
            foregroundHex: fg,
            accentHex: accent,
            scope: .device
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
        if kind == "palettes", builtInPaletteIDs.contains(id) {
            return nil
        }
        if let accountObject = try? ReadingResources.themeLibraryObject(accountRaw),
           let list = accountObject[kind] as? [[String: Any]],
           list.contains(where: { $0["id"] as? String == id }) {
            return .account
        }
        if let deviceObject = try? ReadingResources.themeLibraryObject(deviceRaw),
           let list = deviceObject[kind] as? [[String: Any]],
           list.contains(where: { $0["id"] as? String == id }) {
            return .device
        }
        return nil
    }

    static func upsertPalette(_ draft: ReaderPaletteDraft, in library: inout [String: Any]) {
        let id = draft.id ?? ("palette-" + UUID().uuidString.lowercased())
        let trimmedName = draft.name.trimmingCharacters(in: .whitespacesAndNewlines)
        let entry: [String: Any] = [
            "id": id,
            "name": trimmedName,
            "colors": [
                "bg": draft.backgroundHex,
                "pageBg": draft.backgroundHex,
                "fg": draft.foregroundHex,
                "primary": draft.accentHex,
            ],
        ]
        var list = library["palettes"] as? [[String: Any]] ?? []
        if let index = list.firstIndex(where: { $0["id"] as? String == id }) {
            list[index] = entry
        } else {
            list.append(entry)
        }
        library["palettes"] = list
    }

    static func upsertCssCard(_ draft: ReaderCssCardDraft, in library: inout [String: Any]) {
        let id = draft.id ?? ("css-" + UUID().uuidString.lowercased())
        let trimmedName = draft.name.trimmingCharacters(in: .whitespacesAndNewlines)
        let entry: [String: Any] = [
            "id": id,
            "name": trimmedName,
            "contentCss": draft.contentCss,
            "uiCss": "",
            "assets": [[String: Any]](),
        ]
        var list = library["css"] as? [[String: Any]] ?? []
        if let index = list.firstIndex(where: { $0["id"] as? String == id }) {
            list[index] = entry
        } else {
            list.append(entry)
        }
        library["css"] = list
    }

    static func removeCard(kind: String, id: String, from library: inout [String: Any]) {
        let list = library[kind] as? [[String: Any]] ?? []
        library[kind] = list.filter { $0["id"] as? String != id }

        let themes = library["themes"] as? [[String: Any]] ?? []
        library["themes"] = themes.compactMap { theme -> [String: Any]? in
            guard var cards = theme["cards"] as? [String: Any] else { return theme }
            if kind == "palettes", cards["paletteId"] as? String == id {
                cards.removeValue(forKey: "paletteId")
            } else if kind == "css", cards["cssId"] as? String == id {
                cards["cssId"] = NSNull()
            } else if kind == "highlights", let ids = cards["highlightIds"] as? [String] {
                cards["highlightIds"] = ids.filter { $0 != id }
            }
            let hasPalette = cards["paletteId"] is String
            let hasCss = cards["cssId"] is String
            let hasHighlights = (cards["highlightIds"] as? [String])?.isEmpty == false
            guard hasPalette || hasCss || hasHighlights else { return nil }
            var updated = theme
            updated["cards"] = cards
            return updated
        }
    }
}

struct ReaderPaletteEditorSheet: View {
    let initial: ReaderPaletteDraft
    let canChooseAccountScope: Bool
    let onSave: (ReaderPaletteDraft) async throws -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var name: String
    @State private var backgroundColor: Color
    @State private var foregroundColor: Color
    @State private var accentColorValue: Color
    @State private var scope: ReaderThemeResourceScope
    @State private var saving = false
    @State private var errorMessage: String?

    init(
        initial: ReaderPaletteDraft,
        canChooseAccountScope: Bool,
        onSave: @escaping (ReaderPaletteDraft) async throws -> Void
    ) {
        self.initial = initial
        self.canChooseAccountScope = canChooseAccountScope
        self.onSave = onSave
        _name = State(initialValue: initial.name)
        _backgroundColor = State(initialValue: ReaderThemeLibraryHelper.color(fromHex: initial.backgroundHex) ?? ReaderAppearance.Palette.paper.swatchColor)
        _foregroundColor = State(initialValue: ReaderThemeLibraryHelper.color(fromHex: initial.foregroundHex) ?? ReaderAppearance.Palette.paper.inkColor)
        _accentColorValue = State(initialValue: ReaderThemeLibraryHelper.color(fromHex: initial.accentHex) ?? .secondary)
        _scope = State(initialValue: initial.scope)
    }

    private var canSave: Bool {
        !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !saving
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    VStack(alignment: .leading, spacing: 8) {
                        Text(bookDockText("配色预览"))
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(accentColorValue)
                        Text("窗外的暮色顺着百叶窗缝隙落进房间，茶杯里的热气缓缓升起。")
                            .font(.subheadline)
                            .foregroundStyle(foregroundColor)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(14)
                    .background(backgroundColor, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .strokeBorder(Color.primary.opacity(0.10), lineWidth: 0.5)
                    )
                    .listRowInsets(EdgeInsets(top: 10, leading: 16, bottom: 10, trailing: 16))
                }

                Section {
                    TextField(bookDockText("配色名称"), text: $name)
                    if initial.id == nil && canChooseAccountScope {
                        Picker(bookDockText("保存位置"), selection: $scope) {
                            ForEach(ReaderThemeResourceScope.allCases) { item in
                                Text(item.label).tag(item)
                            }
                        }
                    }
                }

                Section(bookDockText("颜色")) {
                    ColorPicker(bookDockText("背景色"), selection: $backgroundColor, supportsOpacity: false)
                    ColorPicker(bookDockText("文字色"), selection: $foregroundColor, supportsOpacity: false)
                    ColorPicker(bookDockText("强调色"), selection: $accentColorValue, supportsOpacity: false)
                }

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
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("保存")) {
                        save()
                    }
                    .disabled(!canSave)
                }
            }
        }
        .tint(.primary)
        .presentationDetents([.medium, .large])
    }

    private func save() {
        let draft = ReaderPaletteDraft(
            id: initial.id,
            name: name.trimmingCharacters(in: .whitespacesAndNewlines),
            backgroundHex: ReaderThemeLibraryHelper.hexString(from: backgroundColor),
            foregroundHex: ReaderThemeLibraryHelper.hexString(from: foregroundColor),
            accentHex: ReaderThemeLibraryHelper.hexString(from: accentColorValue),
            scope: scope
        )
        saving = true
        errorMessage = nil
        Task { @MainActor in
            defer { saving = false }
            do {
                try await onSave(draft)
                dismiss()
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }
}

struct ReaderCssEditorSheet: View {
    let initial: ReaderCssCardDraft
    let canChooseAccountScope: Bool
    let onSave: (ReaderCssCardDraft) async throws -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var name: String
    @State private var contentCss: String
    @State private var scope: ReaderThemeResourceScope
    @State private var saving = false
    @State private var errorMessage: String?

    init(
        initial: ReaderCssCardDraft,
        canChooseAccountScope: Bool,
        onSave: @escaping (ReaderCssCardDraft) async throws -> Void
    ) {
        self.initial = initial
        self.canChooseAccountScope = canChooseAccountScope
        self.onSave = onSave
        _name = State(initialValue: initial.name)
        _contentCss = State(initialValue: initial.contentCss)
        _scope = State(initialValue: initial.scope)
    }

    private var canSave: Bool {
        !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !saving
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField(bookDockText("样式名称"), text: $name)
                    if initial.id == nil && canChooseAccountScope {
                        Picker(bookDockText("保存位置"), selection: $scope) {
                            ForEach(ReaderThemeResourceScope.allCases) { item in
                                Text(item.label).tag(item)
                            }
                        }
                    }
                }

                Section(bookDockText("正文 CSS")) {
                    TextEditor(text: $contentCss)
                        .font(.system(.footnote, design: .monospaced))
                        .frame(minHeight: 160)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                }

                if let errorMessage {
                    Section {
                        Text(errorMessage)
                            .font(.footnote)
                            .foregroundStyle(.red)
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
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("保存")) {
                        save()
                    }
                    .disabled(!canSave)
                }
            }
        }
        .tint(.primary)
        .presentationDetents([.medium, .large])
    }

    private func save() {
        let draft = ReaderCssCardDraft(
            id: initial.id,
            name: name.trimmingCharacters(in: .whitespacesAndNewlines),
            contentCss: contentCss,
            scope: scope
        )
        saving = true
        errorMessage = nil
        Task { @MainActor in
            defer { saving = false }
            do {
                try await onSave(draft)
                dismiss()
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }
}

struct ReaderShareFileSheet: UIViewControllerRepresentable {
    let url: URL

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: [url], applicationActivities: nil)
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

#Preview("Palette Editor") {
    ReaderPaletteEditorSheet(
        initial: ReaderPaletteDraft(
            id: nil,
            name: "暖纸",
            backgroundHex: "#F4ECE4",
            foregroundHex: "#2C2622",
            accentHex: "#8A7A5F",
            scope: .device
        ),
        canChooseAccountScope: true,
        onSave: { _ in }
    )
}

#Preview("CSS Editor") {
    ReaderCssEditorSheet(
        initial: ReaderCssCardDraft(
            id: nil,
            name: "古籍首行",
            contentCss: "p { text-indent: 2em; }",
            scope: .device
        ),
        canChooseAccountScope: true,
        onSave: { _ in }
    )
}
