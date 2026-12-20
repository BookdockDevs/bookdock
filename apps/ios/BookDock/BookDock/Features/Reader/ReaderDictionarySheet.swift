import SwiftUI

struct ReaderDictionarySheet: View {
    struct PreviewSeed {
        var enabled: [DictionaryItem] = []
        var selected: String = "system"
        var output: DictionaryOutput? = nil
        var failure: String? = nil
        var fallback: URL? = nil
    }

    @Environment(\.dismiss) private var dismiss
    @State private var store: DictionaryStore
    @State private var history: [String]
    @State private var selected: String?
    @State private var output: DictionaryOutput?
    @State private var failure: String?
    @State private var fallback: URL?
    @State private var request = UUID()
    @State private var refresh = true
    @State private var pending = true
    @State private var settings = false
    @State private var system = false
    private let preview: PreviewSeed?
    private var word: String { history.last ?? "" }

    init(selection: String, server: BookDockServer?, preview: PreviewSeed? = nil) {
        let model = DictionaryStore(server)
        if let preview {
            model.ready = true
            model.library.items = preview.enabled
        }
        _store = State(initialValue: model)
        _history = State(initialValue: [selection.split(whereSeparator: \.isWhitespace).joined(separator: " ")])
        let initialSelected: String?
        if let preview {
            initialSelected = preview.selected
        } else if let last = model.last, last == "system" || model.enabled.contains(where: { $0.id == last }) {
            initialSelected = last
        } else {
            initialSelected = model.enabled.first?.id
        }
        _selected = State(initialValue: initialSelected)
        _output = State(initialValue: preview?.output)
        _failure = State(initialValue: preview?.failure)
        _fallback = State(initialValue: preview?.fallback)
        _pending = State(initialValue: preview == nil)
        self.preview = preview
    }

    private var current: DictionaryItem? { store.enabled.first { $0.id == selected } }
    private var isSystemSelected: Bool { selected == "system" || (selected != nil && current == nil) }

    private var sourceTitle: String {
        if isSystemSelected { return bookDockText("系统词典") }
        return current?.name ?? bookDockText("词典")
    }

    private func start(refresh: Bool = false) {
        self.refresh = refresh
        output = nil
        failure = nil
        fallback = nil
        pending = true
        request = UUID()
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                definitionCard
                    .padding(.horizontal, 16)
                    .padding(.top, 4)
                    .padding(.bottom, 18)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .ignoresSafeArea(.container, edges: .bottom)
            .background(Color(.systemGroupedBackground).ignoresSafeArea())
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    sourcePickerMenu
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("完成")) { dismiss() }
                }
            }
        }
        .tint(.primary)
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .sheet(isPresented: $settings, onDismiss: { start(refresh: true) }) {
            NavigationStack { DictionariesSettingsView(server: store.server) }
        }
        .sheet(isPresented: $system) { SystemDefinition(word: word) }
        .task(id: request) { if preview == nil && !settings { await query(request) } }
        .onChange(of: settings) { if settings { request = UUID() } }
    }

    private var sourcePickerMenu: some View {
        Menu {
            if !store.enabled.isEmpty {
                ForEach(store.enabled) { item in
                    Button {
                        selected = item.id
                        start()
                    } label: {
                        if item.id == selected {
                            Label(item.name, systemImage: "checkmark")
                        } else {
                            Text(item.name)
                        }
                    }
                }
                Divider()
            }

            Button {
                openSystem()
            } label: {
                if isSystemSelected {
                    Label(bookDockText("系统词典"), systemImage: "checkmark")
                } else {
                    Text(bookDockText("系统词典"))
                }
            }

            Divider()

            Button {
                settings = true
            } label: {
                Label(bookDockText("管理词典"), systemImage: "gearshape")
            }
        } label: {
            toolbarSourceLabel
        }
        .accessibilityLabel(bookDockText("选择词典"))
    }

    @ViewBuilder
    private var toolbarSourceLabel: some View {
        let content = HStack(spacing: 4) {
            Text(sourceTitle)
                .font(.subheadline.weight(.semibold))
                .lineLimit(1)
            Image(systemName: "chevron.up.chevron.down")
                .font(.caption2.weight(.semibold))
                .foregroundStyle(.secondary)
        }
        .foregroundStyle(.primary)

        if #available(iOS 26.0, *) {
            content
        } else {
            content
                .padding(.horizontal, 10)
                .frame(height: 30)
                .background(Color(.tertiarySystemFill), in: Capsule())
        }
    }

    private var definitionCard: some View {
        VStack(spacing: 0) {
            cardHeader
            Divider()
                .padding(.leading, 16)
            cardContent
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private var cardHeader: some View {
        HStack(alignment: .center, spacing: 8) {
            if history.count > 1 {
                Button {
                    history.removeLast()
                    start()
                } label: {
                    Image(systemName: "chevron.backward")
                        .font(.subheadline.weight(.semibold))
                        .frame(width: 28, height: 28)
                        .background(Color(.tertiarySystemFill), in: Circle())
                }
                .buttonStyle(.plain)
                .foregroundStyle(.primary)
                .accessibilityLabel(bookDockText("返回"))
            }

            VStack(alignment: .leading, spacing: 2) {
                Text(word)
                    .font(.headline)
                    .lineLimit(2)
                    .textSelection(.enabled)

                if let headword = output?.result.headword, headword != word {
                    Text(headword)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            if output?.markup != nil, let link = output?.result.link {
                Link(destination: link) {
                    Image(systemName: "arrow.up.right.square")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.secondary)
                        .frame(width: 30, height: 30)
                }
                .accessibilityLabel(bookDockText("在浏览器中打开"))
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
    }

    @ViewBuilder
    private var cardContent: some View {
        if pending && preview == nil {
            HStack(spacing: 10) {
                ProgressView()
                Text(bookDockText("正在查词…"))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if isSystemSelected {
            Button(bookDockText("打开系统词典")) {
                system = true
            }
            .font(.subheadline.weight(.medium))
            .buttonStyle(.bordered)
            .disabled(word.isEmpty)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if let failure {
            VStack(spacing: 12) {
                Text(failure)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                HStack(spacing: 10) {
                    Button(bookDockText("重试")) { start(refresh: true) }
                        .buttonStyle(.bordered)
                    if let fallback {
                        Link(destination: fallback) {
                            Label(bookDockText("在浏览器中打开"), systemImage: "arrow.up.right.square")
                        }
                        .buttonStyle(.bordered)
                    }
                }
                .font(.subheadline)
            }
            .padding(20)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if let output {
            DictionaryResultView(
                output: output,
                word: word,
                domain: current?.domain,
                showInlineLink: false
            ) { target in
                guard target != word else { return }
                if history.count >= 20 { history.remove(at: 1) }
                history.append(target)
                start()
            }
        } else {
            Text(bookDockText("未找到该词条"))
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }

    private func openSystem() {
        request = UUID()
        selected = "system"
        output = nil
        failure = nil
        fallback = nil
        pending = false
        UserDefaults.standard.set("system", forKey: store.lastKey)
        if preview == nil { system = true }
    }

    private func query(_ id: UUID) async {
        defer { if request == id && !Task.isCancelled { pending = false } }
        do {
            guard !word.isEmpty, word.utf16.count <= 500 else {
                throw DictionaryFailure.validation(bookDockText("请选择不超过 500 个字符的词句。"))
            }
            if selected == nil { selected = store.last }
            if selected == "system" {
                if !system { system = true }
                if refresh { Task { try? await store.load() } }
                return
            }
            if refresh && store.enabled.isEmpty { try await store.load() }
            guard request == id else { return }
            if current == nil { selected = store.enabled.first?.id ?? "system" }
            if selected == "system" {
                if !system { system = true }
                return
            }
            guard let item = current else { return }
            if refresh && !store.enabled.isEmpty {
                Task { try? await store.load() }
            }
            let engine = store.engine(item)
            let result = try await store.lookup(item, word: word, engine: engine) { link in
                if id == request { fallback = DictionaryResult(externalUrl: link).link }
            }
            let value = try await DictionaryOutput(result, engine: engine, mdx: item.mdx)
            try store.check()
            guard request == id else { return }
            output = value
            UserDefaults.standard.set(item.id, forKey: store.lastKey)
        } catch {
            guard request == id, !Task.isCancelled else { return }
            failure = error.localizedDescription
            if case ServerError.api(_, let code, _, let details) = error {
                if code == "DICTIONARY_CHANGED" { failure = DictionaryFailure.changed.localizedDescription }
                else if code == "DICTIONARY_TIMEOUT" { failure = bookDockText("词典请求超时，请重试。") }
                else if code == "DICTIONARY_INVALID", current?.kind == "online" {
                    failure = bookDockText("目标地址无法访问，需为可解析的公网 HTTPS 地址。")
                }
                if let details, let result = try? JSONDecoder().decode(DictionaryResult.self, from: details) { fallback = result.link }
            }
        }
    }
}

private struct SystemDefinition: UIViewControllerRepresentable {
    let word: String
    func makeUIViewController(context: Context) -> UIReferenceLibraryViewController {
        UIReferenceLibraryViewController(term: word)
    }
    func updateUIViewController(_ controller: UIReferenceLibraryViewController, context: Context) {}
}

#Preview("Dictionary – System") {
    ReaderDictionarySheet(
        selection: "ephemeral",
        server: nil,
        preview: .init(selected: "system")
    )
}

#Preview("Dictionary – Matched") {
    let item = DictionaryItem(id: "preview-1", name: "Merriam-Webster", kind: "online", enabled: true, domain: "merriam-webster.com")
    let sampleHTML = """
    <!doctype html><html><head><meta name="viewport" content="width=device-width, initial-scale=1"><style>
    html{color-scheme:light dark;background:transparent;color:CanvasText}
    body{margin:0;padding:12px 16px;font:15px/1.6 system-ui,-apple-system,sans-serif}
    h3{margin:0 0 6px;font-size:0.95em;opacity:0.65}
    </style></head><body>
    <h3>adjective</h3>
    <p>Lasting a very short time; transitory.</p>
    </body></html>
    """
    let output = DictionaryOutput(
        previewResult: DictionaryResult(
            html: sampleHTML,
            headword: "ephemeral",
            status: "matched",
            externalUrl: "https://www.merriam-webster.com/dictionary/ephemeral"
        ),
        markup: sampleHTML
    )
    return ReaderDictionarySheet(
        selection: "ephemeral",
        server: nil,
        preview: .init(enabled: [item], selected: item.id, output: output)
    )
}

#Preview("Dictionary – External") {
    let item = DictionaryItem(id: "preview-ext", name: "Google 搜索", kind: "external", enabled: true, domain: "google.com")
    let output = DictionaryOutput(
        previewResult: DictionaryResult(
            externalUrl: "https://www.google.com/search?q=ephemeral"
        ),
        markup: nil
    )
    return ReaderDictionarySheet(
        selection: "ephemeral",
        server: nil,
        preview: .init(enabled: [item], selected: item.id, output: output)
    )
}

#Preview("Dictionary – Failed") {
    let item = DictionaryItem(id: "preview-1", name: "汉典", kind: "online", enabled: true, domain: "zdic.net")
    return ReaderDictionarySheet(
        selection: "书卷",
        server: nil,
        preview: .init(
            enabled: [item],
            selected: item.id,
            failure: bookDockText("词典请求超时，请重试。"),
            fallback: URL(string: "https://www.zdic.net/hans/%E4%B9%A6%E5%8D%B7")
        )
    )
}
