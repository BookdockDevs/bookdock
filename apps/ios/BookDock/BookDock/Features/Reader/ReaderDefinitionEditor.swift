import SwiftUI

struct ReaderRuleStyle: Codable {
    struct Line: Codable {
        var style: String
        var color: String?
    }
    var textColor: String?
    var backgroundColor: String?
    var underline: Bool?
    var line: Line?
}

struct ReaderHighlightRule: Codable {
    struct Group: Codable {
        var index: Int
        var style = ReaderRuleStyle()
    }
    var id = UUID().uuidString
    var name = ""
    var pattern = ""
    var isRegex = false
    var enabled = true
    var sampleText: String?
    var style: ReaderRuleStyle?
    var groups: [Group]?
}

struct ReaderCombination: Codable {
    var paletteId: String?
    var cssId: String?
    var highlightIds: [String] = []
}

struct ReaderDefinition: Identifiable {
    let id = UUID()
    let kind: String
    let originalID: String?
    var scope: ReaderThemeResourceScope
    var rule = ReaderHighlightRule()
    var cards = ReaderCombination()

    func fields() throws -> [String: Any] {
        let encoder = JSONEncoder()
        if kind == "themes" {
            return ["name": rule.name, "cards": try JSONSerialization.jsonObject(with: encoder.encode(cards))]
        }
        var result = try JSONSerialization.jsonObject(with: encoder.encode(rule)) as? [String: Any] ?? [:]
        result.removeValue(forKey: "id")
        return result
    }
}

private struct ReaderRuleStyleEditor: View {
    @Binding var style: ReaderRuleStyle

    var body: some View {
        color(bookDockText("文字色"), $style.textColor)
        color(bookDockText("背景色"), $style.backgroundColor)
        Picker(bookDockText("线条样式"), selection: Binding(
            get: { style.line?.style ?? (style.underline == true ? "solid" : "") },
            set: { value in
                style.underline = nil
                style.line = value.isEmpty ? nil : .init(style: value, color: style.line?.color)
            }
        )) {
            Text(bookDockText("无")).tag("")
            Text(bookDockText("实线")).tag("solid")
            Text(bookDockText("虚线")).tag("dashed")
            Text(bookDockText("波浪线")).tag("wavy")
        }
        if style.line != nil || style.underline == true {
            color(bookDockText("线条颜色"), Binding(
                get: { style.line?.color },
                set: { value in
                    style.line = .init(style: style.line?.style ?? "solid", color: value)
                    style.underline = nil
                }
            ))
        }
    }

    private func color(_ title: String, _ value: Binding<String?>) -> some View {
        HStack {
            ColorPicker(title, selection: Binding(
                get: { value.wrappedValue.flatMap(ReaderThemeLibraryHelper.color) ?? .primary },
                set: { value.wrappedValue = ReaderThemeLibraryHelper.hexString(from: $0) }
            ), supportsOpacity: false)
            if value.wrappedValue != nil {
                Button { value.wrappedValue = nil } label: { Image(systemName: "xmark.circle") }
                    .buttonStyle(.borderless).accessibilityLabel(bookDockText("清除颜色"))
            } else {
                Text(bookDockText("默认")).foregroundStyle(.secondary)
            }
        }
    }
}

struct ReaderRuleSample: View {
    let style: ReaderRuleStyle?
    var body: some View {
        let ink = style?.textColor.flatMap(ReaderThemeLibraryHelper.color) ?? .primary
        Text("Aa").foregroundStyle(ink).padding(.horizontal, 4)
            .background(style?.backgroundColor.flatMap(ReaderThemeLibraryHelper.color) ?? .clear)
            .overlay(alignment: .bottom) {
                if style?.line != nil || style?.underline == true {
                    let line = style?.line
                    Canvas { context, size in
                        var path = Path()
                        path.move(to: CGPoint(x: 0, y: 2))
                        for x in 1...max(1, Int(size.width)) {
                            path.addLine(to: CGPoint(x: CGFloat(x), y: 2 + (line?.style == "wavy" ? sin(CGFloat(x)) : 0)))
                        }
                        context.stroke(path, with: .color(line?.color.flatMap(ReaderThemeLibraryHelper.color) ?? ink),
                                       style: StrokeStyle(lineWidth: 1, dash: line?.style == "dashed" ? [3, 2] : []))
                    }.frame(height: 4)
                }
            }
    }
}

struct ReaderComponentLibrary {
    let device: String?
    let account: String?
    let instance: String?
    let connected: Bool
    let imageData: (String) async throws -> Data
    let savePalette: (ReaderPaletteDraft) async throws -> Void
    let saveCss: (ReaderCssCardDraft) async throws -> Void
    let themeCopy: ReaderThemeCopy?

    let fonts: [ReaderFontOption]
    private let resources: ReaderThemeSelectionIndex

    init(device: String?, account: String?, instance: String? = nil, connected: Bool, fonts: [ReaderFontOption] = [],
         imageData: @escaping (String) async throws -> Data,
         savePalette: @escaping (ReaderPaletteDraft) async throws -> Void,
         saveCss: @escaping (ReaderCssCardDraft) async throws -> Void,
         themeCopy: ReaderThemeCopy? = nil) {
        self.device = device
        self.account = account
        self.instance = instance
        self.connected = connected
        self.imageData = imageData
        self.savePalette = savePalette
        self.saveCss = saveCss
        self.themeCopy = themeCopy
        self.fonts = fonts
        resources = ReaderThemeSelectionIndex(device: device, account: connected ? account : nil, ownedInstance: instance)
    }

    func source(_ kind: String, _ id: String) -> ReaderThemeResourceScope? {
        resources.editableScope(kind, id)
    }

    func raw(_ scope: ReaderThemeResourceScope) -> String? {
        scope == .device ? device : scope == .instance ? instance : account
    }
}

struct ReaderTrial {
    let id = UUID()
    let draft: ReaderComponentDraft
    var parent: ReaderDefinition?
    var saved: [ReaderComponentDraft] = []
    var cursor: NSRange?

    var previewDraft: ReaderComponentDraft {
        let name = bookDockText("试用")
        switch draft {
        case .palette(var value):
            value.name = name
            return .palette(value)
        case .css(var value):
            value.name = name
            return .css(value)
        case .definition(var value):
            value.rule.name = name
            return .definition(value)
        }
    }
}

extension EnvironmentValues {
    @Entry var startReaderTrial: ((ReaderTrial) throws -> Void)?
}

enum ReaderComponentDraft: Identifiable {
    case palette(ReaderPaletteDraft)
    case css(ReaderCssCardDraft)
    case definition(ReaderDefinition)

    var id: String {
        switch self {
        case .palette(let value): value.resourceID
        case .css(let value): value.resourceID
        case .definition(let value): value.originalID ?? value.id.uuidString.lowercased()
        }
    }

    var name: String {
        switch self {
        case .palette(let value): value.name
        case .css(let value): value.name
        case .definition(let value): value.rule.name
        }
    }

    var kind: String {
        switch self {
        case .palette: "palettes"
        case .css: "css"
        case .definition(let value): value.kind
        }
    }

    var scope: ReaderThemeResourceScope {
        switch self {
        case .palette(let value): value.scope
        case .css(let value): value.scope
        case .definition(let value): value.scope
        }
    }
}

extension ReaderDefinition {
    mutating func recordSavedComponent(_ draft: ReaderComponentDraft, in components: inout [ReaderComponentDraft]) {
        let item: ReaderComponentDraft
        switch draft {
        case .palette(var value):
            if value.id == nil { cards.paletteId = draft.id }
            value.id = draft.id
            value.wallpaper?.data = nil
            item = .palette(value)
        case .css(var value):
            if value.id == nil { cards.cssId = draft.id }
            value.id = draft.id
            for index in value.assets.indices { value.assets[index].data = nil }
            item = .css(value)
        case .definition(let value):
            if value.originalID == nil, !cards.highlightIds.contains(draft.id) {
                cards.highlightIds.append(draft.id)
            }
            item = .definition(ReaderDefinition(kind: value.kind, originalID: draft.id, scope: value.scope, rule: value.rule))
        }
        components.removeAll { $0.kind == item.kind && $0.id == item.id }
        components.append(item)
    }
}

struct ReaderDefinitionEditor: View {
    @Environment(\.startReaderTrial) private var startTrial
    @State private var draft: ReaderDefinition
    let snapshot: ReaderAppearanceSnapshot
    let library: ReaderComponentLibrary?
    @State private var component: ReaderComponentDraft?
    @State private var savedComponents: [ReaderComponentDraft] = []
    let onSave: (ReaderDefinition) async throws -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var failure: String?
    @State private var saving = false
    @State private var captureCount = 0
    private var theme: Bool { draft.kind == "themes" }

    init(
        draft: ReaderDefinition, snapshot: ReaderAppearanceSnapshot, library: ReaderComponentLibrary? = nil,
        savedComponents: [ReaderComponentDraft] = [], onSave: @escaping (ReaderDefinition) async throws -> Void
    ) {
        _draft = State(initialValue: draft)
        _savedComponents = State(initialValue: savedComponents)
        self.snapshot = snapshot
        self.library = library
        self.onSave = onSave
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField(bookDockText("名称"), text: $draft.rule.name)
                    if let failure { Text(failure).foregroundStyle(.red).font(.footnote) }
                }
                if theme { combination } else { highlight }
                ThemeAvailability(scope: $draft.scope, builtin: theme && ReaderThemeLibraryHelper.builtInPaletteIDs.contains(draft.originalID ?? ""), inSection: true)
            }
            .disabled(saving)
            .listSectionSpacing(.compact)
            .navigationTitle(theme ? bookDockText("主题组合") : bookDockText("高亮规则"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(bookDockText("取消")) { dismiss() }.disabled(saving) }
                ToolbarItem(placement: .primaryAction) {
                    if let startTrial {
                        Button(bookDockText("试用")) {
                            do {
                                let request = ReaderTrial(draft: .definition(draft), saved: savedComponents)
                                if !theme, case .definition(let preview) = request.previewDraft,
                                   !(try DeviceCatalogStore().highlightIssue(preview.rule)).isEmpty {
                                    failure = bookDockText("请检查匹配表达式及捕获组编号。")
                                    return
                                }
                                try startTrial(request)
                            } catch { failure = error.localizedDescription }
                        }.disabled(saving)
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("保存")) { save() }
                        .disabled(saving || draft.rule.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
        .interactiveDismissDisabled(saving)
        .sheet(item: $component) { item in
            Group {
                if let library {
                    switch item {
                    case .palette(let palette):
                        ReaderPaletteEditorSheet(initial: palette, imageData: library.imageData) { value in
                            try await library.savePalette(value)
                            draft.recordSavedComponent(.palette(value), in: &savedComponents)
                        }
                    case .css(let css):
                        ReaderCssEditorSheet(initial: css, fonts: library.fonts, imageData: library.imageData) { value in
                            try await library.saveCss(value)
                            draft.recordSavedComponent(.css(value), in: &savedComponents)
                        }
                    case .definition(let definition):
                        ReaderDefinitionEditor(draft: definition, snapshot: snapshot) { value in
                            try await onSave(value)
                            draft.recordSavedComponent(.definition(value), in: &savedComponents)
                        }
                    }
                }
            }
            .environment(\.startReaderTrial, startTrial.map { start in
                { trial in
                    var nested = trial
                    nested.parent = draft
                    nested.saved = savedComponents
                    try start(nested)
                }
            })
        }
    }

    private func items(_ kind: String) -> [ReaderThemeCardItem] {
        var items: [ReaderThemeCardItem]
        switch kind {
        case "palettes": items = snapshot.palettes.map { ReaderThemeCardItem(id: $0.id, name: $0.name) }
        case "css": items = snapshot.cssCards
        default: items = snapshot.highlightCards
        }
        for item in savedComponents where item.kind == kind {
            let option = ReaderThemeCardItem(id: item.id, name: item.name)
            if let index = items.firstIndex(where: { $0.id == item.id }) { items[index] = option }
            else { items.append(option) }
        }
        return items
    }

    private func source(_ kind: String, _ id: String) -> ReaderThemeResourceScope? {
        if let item = savedComponents.first(where: { $0.kind == kind && $0.id == id }) { return item.scope }
        if kind == "palettes", ReaderThemeLibraryHelper.builtInPaletteIDs.contains(id) {
            return library?.connected == true ? .account : .device
        }
        return library?.source(kind, id)
    }

    private func selected(_ kind: String, _ id: String) -> Bool {
        switch kind {
        case "palettes": draft.cards.paletteId == id
        case "css": draft.cards.cssId == id
        default: draft.cards.highlightIds.contains(id)
        }
    }

    private func select(_ kind: String, _ id: String) {
        let active = selected(kind, id)
        switch kind {
        case "palettes": draft.cards.paletteId = active ? nil : id
        case "css": draft.cards.cssId = active ? nil : id
        default:
            if active { draft.cards.highlightIds.removeAll { $0 == id } }
            else { draft.cards.highlightIds.append(id) }
        }
    }

    private func edit(_ kind: String, _ id: String? = nil) {
        if let id, let saved = savedComponents.first(where: { $0.kind == kind && $0.id == id }) {
            component = saved
            return
        }
        let scope = id.flatMap { source(kind, $0) } ?? (library?.connected == true ? .account : .device)
        let raw = library?.raw(scope)
        do {
            switch kind {
            case "palettes":
                var value = ReaderPaletteDraft(id: nil, name: "", backgroundHex: "#F4ECE4", foregroundHex: "#2C2622", accentHex: "#8A7A5F", scope: scope)
                if let id {
                    guard let existing = ReaderThemeLibraryHelper.findPalette(id: id, in: raw) ?? ReaderThemeLibraryHelper.findPalette(id: id, in: try? DeviceCatalogStore().initialThemeLibrary()) else { throw PublicationError.invalid }
                    value = existing
                    value.scope = scope
                }
                component = .palette(value)
            case "css":
                var value = ReaderCssCardDraft(id: nil, name: "", contentCss: "", scope: scope)
                if let id {
                    guard let existing = ReaderThemeLibraryHelper.findCssCard(id: id, in: raw) else { throw PublicationError.invalid }
                    value = existing
                    value.scope = scope
                }
                component = .css(value)
            default:
                var value = ReaderDefinition(kind: kind, originalID: id, scope: scope)
                if let id {
                    let library = try ReadingResources.themeLibraryObject(raw)
                    guard let record = (library[kind] as? [[String: Any]])?.first(where: { $0["id"] as? String == id }) else {
                        throw PublicationError.invalid
                    }
                    value.rule = try JSONDecoder().decode(ReaderHighlightRule.self, from: JSONSerialization.data(withJSONObject: record))
                }
                component = .definition(value)
            }
        } catch { failure = error.localizedDescription }
    }

    @ViewBuilder private var combination: some View {
        options("palettes", bookDockText("配色"))
        options("css", bookDockText("自定义 CSS"))
        options("highlights", bookDockText("高亮规则"))
    }

    private func options(_ kind: String, _ title: String) -> some View {
        let list = items(kind)
        return Section {
            if kind == "palettes" {
                ReaderThemeGalleryLayout.row {
                    ForEach(list) { item in
                        paletteSwatch(item)
                    }
                }
                .listRowInsets(EdgeInsets(top: 4, leading: 0, bottom: 4, trailing: 0))
                .listRowBackground(Color.clear)
            } else {
                if list.isEmpty {
                    Text(kind == "css" ? bookDockText("暂无自定义 CSS") : bookDockText("暂无规则"))
                        .foregroundStyle(.secondary)
                }
                ForEach(list) { item in
                    let active = selected(kind, item.id)
                    ReaderThemeChoiceRow(selected: active, action: { select(kind, item.id) }) {
                        if kind == "highlights" {
                            ReaderRuleSample(style: sampleStyle(item.id))
                        }
                        Text(item.name)
                    }
                    .contextMenu { componentMenu(kind, item.id) }
                }
            }
        } header: {
            HStack {
                Text(title)
                Spacer()
                Button { edit(kind) } label: {
                    Image(systemName: "plus")
                        .font(.subheadline.weight(.medium))
                }
                .buttonStyle(.borderless)
                .accessibilityLabel(bookDockText("新建") + title)
            }
        }
    }

    private func paletteSwatch(_ item: ReaderThemeCardItem) -> some View {
        let active = selected("palettes", item.id)
        let sample = paletteSample(item.id)
        return Button {
            select("palettes", item.id)
        } label: {
            VStack(spacing: 5) {
                Text("A")
                    .font(.title3)
                    .foregroundStyle(sample?.foreground ?? .primary)
                    .frame(width: 46, height: 46)
                    .background {
                        if let sample, let library {
                            sample.paper(library.imageData)
                        } else {
                            Color(.secondarySystemBackground)
                        }
                    }
                    .clipShape(Circle())
                    .overlay(Circle().strokeBorder(active ? Color.primary : .primary.opacity(0.12), lineWidth: active ? 2 : 1))
                    .overlay(alignment: .bottomTrailing) {
                        if active {
                            Image(systemName: "checkmark.circle.fill")
                                .foregroundStyle(.primary)
                                .background(Color(.systemBackground), in: Circle())
                        }
                    }
                Text(item.name)
                    .font(.caption)
                    .lineLimit(1)
            }
            .frame(width: ReaderThemeGalleryLayout.paletteWidth)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(active ? .isSelected : [])
        .contextMenu { componentMenu("palettes", item.id) }
    }

    @ViewBuilder private func componentMenu(_ kind: String, _ id: String) -> some View {
        let origin = source(kind, id)
        if origin != nil {
            Button { edit(kind, id) } label: { Label(bookDockText("编辑"), systemImage: "pencil") }
        }
        if let themeCopy = library?.themeCopy {
            Button {
                guard !saving else { return }
                saving = true
                failure = nil
                Task {
                    defer { saving = false }
                    do { try await themeCopy.copy(kind, id, origin) }
                    catch { failure = BookDockServer.userFacingMessage(for: error) }
                }
            } label: {
                Label(bookDockText("复制"), systemImage: "doc.on.doc")
            }
        }
    }

    private func paletteSample(_ id: String) -> ReaderThemeOption? {
        if case .palette(let value) = savedComponents.first(where: { $0.kind == "palettes" && $0.id == id }) {
            let background = ReaderThemeLibraryHelper.color(fromHex: value.backgroundHex) ?? Color(.systemBackground)
            let foreground = ReaderThemeLibraryHelper.color(fromHex: value.foregroundHex) ?? .primary
            let accent = ReaderThemeLibraryHelper.color(fromHex: value.accentHex) ?? .accentColor
            return ReaderThemeOption(
                id: id,
                name: value.name,
                background: background,
                foreground: foreground,
                accent: accent,
                wallpaperID: value.wallpaper?.id,
                opacity: value.opacity ?? 1,
                blur: value.blur ?? 0
            )
        }
        return snapshot.palettes.first(where: { $0.id == id })
    }

    private func sampleStyle(_ id: String) -> ReaderRuleStyle? {
        if case .definition(let value) = savedComponents.first(where: { $0.kind == "highlights" && $0.id == id }) {
            return value.rule.style
        }
        guard let scope = source("highlights", id),
              let data = try? ReadingResources.themeLibraryObject(library?.raw(scope)),
              let item = (data["highlights"] as? [[String: Any]])?.first(where: { $0["id"] as? String == id }),
              let bytes = try? JSONSerialization.data(withJSONObject: item) else { return nil }
        return try? JSONDecoder().decode(ReaderHighlightRule.self, from: bytes).style
    }

    @ViewBuilder private var highlight: some View {
        Section {
            Toggle(bookDockText("正则表达式"), isOn: $draft.rule.isRegex)
                .tint(nil as Color?)
                .onChange(of: draft.rule.isRegex) { if !draft.rule.isRegex { draft.rule.groups = nil } }
            TextField(bookDockText("匹配内容"), text: $draft.rule.pattern, axis: .vertical)
                .textInputAutocapitalization(.never).autocorrectionDisabled()
        } header: {
            Text(bookDockText("匹配"))
        } footer: {
            if draft.rule.isRegex, captureCount > 0 {
                Text(String(format: bookDockText("可用捕获组 %lld 个"), captureCount))
            }
        }
        Section {
            ReaderRuleStyleEditor(style: Binding(get: { draft.rule.style ?? ReaderRuleStyle() }, set: { draft.rule.style = $0 }))
        } header: {
            HStack { Text(bookDockText("整体样式")); Spacer(); ReaderRuleSample(style: draft.rule.style) }
        }
        if draft.rule.isRegex {
            ForEach(Array((draft.rule.groups ?? []).indices), id: \.self) { index in
                group(index)
            }
            let used = Set((draft.rule.groups ?? []).map(\.index))
            if let next = (0..<captureCount).first(where: { !used.contains($0 + 1) }) {
                Button(bookDockText("添加捕获组样式")) {
                    draft.rule.groups = (draft.rule.groups ?? []) + [.init(index: next + 1, style: .init(textColor: "#B8860B"))]
                }
            }
        }
        Section(bookDockText("效果预览")) {
            ReaderHighlightPreview(rule: draft.rule) { sample in
                draft.rule.sampleText = sample.isEmpty ? nil : sample
            }
            .frame(height: 116)
        }
        .onChange(of: draft.rule.pattern, initial: true) { updateCaptureCount() }
        .onChange(of: draft.rule.isRegex) { updateCaptureCount() }
    }

    private func updateCaptureCount() {
        captureCount = draft.rule.isRegex ? (try? DeviceCatalogStore().captureCount(draft.rule)) ?? 0 : 0
    }

    private func group(_ index: Int) -> some View {
        let binding = Binding<ReaderHighlightRule.Group>(
            get: { (draft.rule.groups ?? []).dropFirst(index).first ?? .init(index: 1) },
            set: { if draft.rule.groups?.indices.contains(index) == true { draft.rule.groups?[index] = $0 } }
        )
        return Section {
            Text(String(format: bookDockText("捕获组 %lld"), binding.wrappedValue.index))
                .foregroundStyle(binding.wrappedValue.index > captureCount ? Color.red : Color.primary)
            ReaderRuleStyleEditor(style: binding.style)
            Button(bookDockText("移除"), role: .destructive) { draft.rule.groups?.remove(at: index) }
        }
    }

    private func save() {
        draft.rule.name = draft.rule.name.trimmingCharacters(in: .whitespacesAndNewlines)
        saving = true
        Task {
            defer { saving = false }
            do {
                if theme {
                    let cards = draft.cards
                    guard cards.paletteId != nil || cards.cssId != nil || !cards.highlightIds.isEmpty else {
                        failure = bookDockText("至少选择一个组件。")
                        return
                    }
                } else {
                    if !draft.rule.isRegex { draft.rule.groups = nil }
                    let groups = draft.rule.groups ?? []
                    let issue = try DeviceCatalogStore().highlightIssue(draft.rule)
                    guard issue.isEmpty, Set(groups.map(\.index)).count == groups.count else {
                        failure = bookDockText("请检查名称、匹配表达式及捕获组编号。")
                        return
                    }
                }
                try await onSave(draft)
                dismiss()
            } catch { failure = error.localizedDescription }
        }
    }
}

#Preview("主题组合 · 选择组件") {
    ReaderDefinitionEditor(
        draft: ReaderDefinition(kind: "themes", originalID: nil, scope: .device, cards: ReaderCombination(paletteId: "cream", cssId: "indent")),
        snapshot: ReaderAppearanceSnapshot(values: [
            "cssCards": [["id": "indent", "name": "小说排版"]],
            "highlightCards": [["id": "quote", "name": "对话高亮"]],
        ], fallbackAppearance: ReaderAppearance(), fallbackShowHeaderFooter: true,
                                           availableFonts: [], availableFontNames: [:], isTXT: false),
        library: ReaderComponentLibrary(device: nil, account: nil, connected: true, imageData: { _ in throw PublicationError.invalid },
                                        savePalette: { _ in }, saveCss: { _ in }),
        onSave: { _ in }
    )
}

#Preview("高亮规则 · 捕获组") {
    ReaderDefinitionEditor(draft: ReaderDefinition(kind: "highlights", originalID: nil, scope: .device,
        rule: ReaderHighlightRule(name: "对话", pattern: "“(.*?)”", isRegex: true, sampleText: "她说：“明天见。”", style: .init(backgroundColor: "#E5BC63"), groups: [.init(index: 1)])),
        snapshot: ReaderAppearanceSnapshot(values: [:], fallbackAppearance: ReaderAppearance(), fallbackShowHeaderFooter: true, availableFonts: [], availableFontNames: [:], isTXT: false), onSave: { _ in })
}
