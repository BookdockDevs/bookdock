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

    static func smartPalette(forBackgroundHex backgroundHex: String) -> (foregroundHex: String, accentHex: String) {
        guard let rgb = parseHexRGB(backgroundHex) else {
            return ("#1C1917", "#57534E")
        }
        let dark = isDark(rgb)
        let hsl = rgbToHsl(rgb)

        if dark {
            let fg = mixRGB(parseHexRGB("#E4E4E7")!, rgb, weight: 0.1)
            let accent: String
            if hsl.s > 0.15 {
                accent = hslToHex(h: (hsl.h + 30).truncatingRemainder(dividingBy: 360), s: min(0.7, hsl.s * 1.5 + 0.2), l: 0.65)
            } else {
                accent = "#9CA3AF"
            }
            return (toHex(fg), accent)
        } else {
            let fg = mixRGB(parseHexRGB("#18181B")!, rgb, weight: 0.15)
            let accent: String
            if hsl.s > 0.08 {
                if hsl.h >= 20 && hsl.h < 65 {
                    accent = "#8A7A5F"
                } else if hsl.h >= 65 && hsl.h < 170 {
                    accent = "#4A7A5F"
                } else {
                    accent = hslToHex(h: hsl.h, s: min(0.6, hsl.s + 0.2), l: 0.42)
                }
            } else {
                accent = "#57534E"
            }
            return (toHex(fg), accent)
        }
    }

    private static func parseHexRGB(_ hex: String) -> (r: Double, g: Double, b: Double)? {
        let trimmed = hex.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.count == 7, trimmed.first == "#",
              let value = UInt32(trimmed.dropFirst(), radix: 16) else { return nil }
        return (
            Double((value >> 16) & 255),
            Double((value >> 8) & 255),
            Double(value & 255)
        )
    }

    private static func toHex(_ rgb: (r: Double, g: Double, b: Double)) -> String {
        let clamp = { (v: Double) -> Int in min(255, max(0, Int(v.rounded()))) }
        return String(format: "#%02X%02X%02X", clamp(rgb.r), clamp(rgb.g), clamp(rgb.b))
    }

    private static func mixRGB(_ a: (r: Double, g: Double, b: Double), _ b: (r: Double, g: Double, b: Double), weight: Double) -> (r: Double, g: Double, b: Double) {
        let w = min(1, max(0, weight))
        return (a.r + (b.r - a.r) * w, a.g + (b.g - a.g) * w, a.b + (b.b - a.b) * w)
    }

    private static func isDark(_ rgb: (r: Double, g: Double, b: Double)) -> Bool {
        let linear = { (channel: Double) -> Double in
            let s = channel / 255.0
            return s <= 0.03928 ? s / 12.92 : pow((s + 0.055) / 1.055, 2.4)
        }
        let luminance = 0.2126 * linear(rgb.r) + 0.7152 * linear(rgb.g) + 0.0722 * linear(rgb.b)
        return luminance < 0.5
    }

    private static func rgbToHsl(_ rgb: (r: Double, g: Double, b: Double)) -> (h: Double, s: Double, l: Double) {
        let r = rgb.r / 255.0
        let g = rgb.g / 255.0
        let b = rgb.b / 255.0
        let maxC = max(r, g, b)
        let minC = min(r, g, b)
        let l = (maxC + minC) / 2.0
        guard maxC != minC else { return (0, 0, l) }
        let d = maxC - minC
        let s = l > 0.5 ? d / (2.0 - maxC - minC) : d / (maxC + minC)
        let h: Double
        if maxC == r {
            h = (g - b) / d + (g < b ? 6.0 : 0.0)
        } else if maxC == g {
            h = (b - r) / d + 2.0
        } else {
            h = (r - g) / d + 4.0
        }
        return (h * 60.0, s, l)
    }

    private static func hslToHex(h: Double, s: Double, l: Double) -> String {
        let hue = ((h.truncatingRemainder(dividingBy: 360.0) + 360.0).truncatingRemainder(dividingBy: 360.0)) / 60.0
        let c = (1.0 - abs(2.0 * l - 1.0)) * s
        let x = c * (1.0 - abs(hue.truncatingRemainder(dividingBy: 2.0) - 1.0))
        let m = l - c / 2.0
        let rgb: (Double, Double, Double)
        if hue < 1 { rgb = (c, x, 0) }
        else if hue < 2 { rgb = (x, c, 0) }
        else if hue < 3 { rgb = (0, c, x) }
        else if hue < 4 { rgb = (0, x, c) }
        else if hue < 5 { rgb = (x, 0, c) }
        else { rgb = (c, 0, x) }
        return toHex(((rgb.0 + m) * 255.0, (rgb.1 + m) * 255.0, (rgb.2 + m) * 255.0))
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
    let onSave: (ReaderPaletteDraft) async throws -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var name: String
    @State private var backgroundColor: Color
    @State private var foregroundColor: Color
    @State private var accentColorValue: Color
    @State private var saving = false
    @State private var errorMessage: String?

    init(
        initial: ReaderPaletteDraft,
        onSave: @escaping (ReaderPaletteDraft) async throws -> Void
    ) {
        self.initial = initial
        self.onSave = onSave
        _name = State(initialValue: initial.name)
        _backgroundColor = State(initialValue: ReaderThemeLibraryHelper.color(fromHex: initial.backgroundHex) ?? ReaderAppearance.Palette.paper.swatchColor)
        _foregroundColor = State(initialValue: ReaderThemeLibraryHelper.color(fromHex: initial.foregroundHex) ?? ReaderAppearance.Palette.paper.inkColor)
        _accentColorValue = State(initialValue: ReaderThemeLibraryHelper.color(fromHex: initial.accentHex) ?? .secondary)
    }

    private var canSave: Bool {
        !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !saving
    }

    private var smartPaletteMatch: (foregroundHex: String, accentHex: String) {
        let bgHex = ReaderThemeLibraryHelper.hexString(from: backgroundColor)
        return ReaderThemeLibraryHelper.smartPalette(forBackgroundHex: bgHex)
    }

    private var matchesSmartPalette: Bool {
        let currentFg = ReaderThemeLibraryHelper.hexString(from: foregroundColor).uppercased()
        let currentAccent = ReaderThemeLibraryHelper.hexString(from: accentColorValue).uppercased()
        return currentFg == smartPaletteMatch.foregroundHex.uppercased()
            && currentAccent == smartPaletteMatch.accentHex.uppercased()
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
                    .background(backgroundColor, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 16, style: .continuous)
                            .strokeBorder(Color.primary.opacity(0.10), lineWidth: 0.5)
                    )
                    .listRowBackground(Color.clear)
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
                        .foregroundStyle(matchesSmartPalette ? Color.secondary : Color.accentColor)
                        .disabled(matchesSmartPalette)
                    }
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
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
    }

    private func applySmartPalette() {
        let smart = smartPaletteMatch
        if let fg = ReaderThemeLibraryHelper.color(fromHex: smart.foregroundHex) {
            foregroundColor = fg
        }
        if let accent = ReaderThemeLibraryHelper.color(fromHex: smart.accentHex) {
            accentColorValue = accent
        }
    }

    private func save() {
        let draft = ReaderPaletteDraft(
            id: initial.id,
            name: name.trimmingCharacters(in: .whitespacesAndNewlines),
            backgroundHex: ReaderThemeLibraryHelper.hexString(from: backgroundColor),
            foregroundHex: ReaderThemeLibraryHelper.hexString(from: foregroundColor),
            accentHex: ReaderThemeLibraryHelper.hexString(from: accentColorValue),
            scope: initial.scope
        )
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

struct ReaderCssEditorSheet: View {
    let initial: ReaderCssCardDraft
    let onSave: (ReaderCssCardDraft) async throws -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var name: String
    @State private var contentCss: String
    @State private var saving = false
    @State private var errorMessage: String?
    @FocusState private var cssFocused: Bool

    init(
        initial: ReaderCssCardDraft,
        onSave: @escaping (ReaderCssCardDraft) async throws -> Void
    ) {
        self.initial = initial
        self.onSave = onSave
        _name = State(initialValue: initial.name)
        _contentCss = State(initialValue: initial.contentCss)
    }

    private var canSave: Bool {
        !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !saving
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

                ZStack(alignment: .topLeading) {
                    if contentCss.isEmpty {
                        Text("/* 示例:\np {\n  text-indent: 2em;\n}\n*/")
                            .font(.system(.footnote, design: .monospaced))
                            .foregroundStyle(.tertiary)
                            .padding(.horizontal, 20)
                            .padding(.vertical, 16)
                            .allowsHitTesting(false)
                    }

                    TextEditor(text: $contentCss)
                        .font(.system(.footnote, design: .monospaced))
                        .scrollContentBackground(.hidden)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .keyboardType(.asciiCapable)
                        .focused($cssFocused)
                }
            }
            .background(Color(.systemBackground))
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
                ToolbarItemGroup(placement: .keyboard) {
                    if cssFocused {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 12) {
                                ForEach(["{", "}", ":", ";", "!important"], id: \.self) { snippet in
                                    Button(snippet) {
                                        contentCss.append(snippet)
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
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
    }

    private func save() {
        let draft = ReaderCssCardDraft(
            id: initial.id,
            name: name.trimmingCharacters(in: .whitespacesAndNewlines),
            contentCss: contentCss,
            scope: initial.scope
        )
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
            scope: .account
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
