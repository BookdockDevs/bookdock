import SwiftUI

struct DictionaryRuleEditor: View {
    @Environment(\.dismiss) private var dismiss
    let store: DictionaryStore
    let item: DictionaryItem?
    @State private var name: String
    @State private var external: Bool
    @State private var url: String
    @State private var json: String
    @State private var shared: Bool
    @State private var relay: Bool
    @State private var word = ""
    @State private var error: String?
    @State private var output: DictionaryOutput?
    @State private var busy = false
    @State private var operation: Task<Void, Never>?
    @State private var expanded = false
    private var editable: Bool { item == nil || (item?.mine == true && item?.mdx == false) }

    init(store: DictionaryStore, item: DictionaryItem?) {
        self.store = store
        self.item = item
        let file = item.flatMap { store.library.rules[$0.id] }
        _name = State(initialValue: item?.name ?? "")
        _external = State(initialValue: item?.kind == "external")
        _url = State(initialValue: file?.fields["url"] as? String ?? "")
        _json = State(initialValue: file?.fields["kind"] as? String == "online" ? file?.json ?? "" : """
        {
          "kind": "online",
          "request": {
            "method": "GET",
            "url": "https://example.org/{{word}}"
          },
          "extract": {
            "mode": "css",
            "sections": [{ "selector": ".definition" }]
          }
        }
        """)
        _shared = State(initialValue: item?.scope == "instance")
        _relay = State(initialValue: item.map(store.proxy) ?? false)
    }

    var body: some View {
        NavigationStack {
            Form {
                if let error {
                    Section {
                        HStack(alignment: .top, spacing: 8) {
                            Image(systemName: "exclamationmark.triangle.fill")
                                .foregroundStyle(.red)
                            Text(error)
                                .font(.footnote)
                                .foregroundStyle(.red)
                                .textSelection(.enabled)
                        }
                    }
                }

                if editable {
                    Section {
                        Picker(bookDockText("类型"), selection: $external) {
                            Text(bookDockText("在线提取")).tag(false)
                            Text(bookDockText("外链")).tag(true)
                        }
                        .pickerStyle(.segmented)
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets(top: 0, leading: 0, bottom: 0, trailing: 0))
                    }
                }

                Section {
                    TextField(bookDockText("显示名称"), text: $name)
                    if !editable, let item {
                        if let domain = item.domain {
                            LabeledContent(bookDockText("来源"), value: domain)
                        } else if !item.fileNames.isEmpty {
                            LabeledContent(bookDockText("文件"), value: item.fileNames.joined(separator: ", "))
                        }
                    }
                }

                if editable {
                    Section {
                        if external {
                            TextField("https://example.org/{{word}}", text: $url, axis: .vertical)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                        } else {
                            code.frame(minHeight: 220)
                            HStack {
                                Button(bookDockText("格式化")) { format() }
                                Spacer()
                                Button(bookDockText("全屏编辑")) { expanded = true }
                            }
                            .buttonStyle(.borderless)
                        }
                    } footer: {
                        Text(bookDockText("使用 {{word}} 表示查询词。"))
                    }

                    if !external && store.server != nil {
                        Section {
                            Toggle(bookDockText("经实例查询"), isOn: $relay)
                                .tint(nil as Color?)
                        } footer: {
                            Text(bookDockText("开启后，预览和查词会将查询词发送给实例。仅对本机当前账号生效。"))
                        }
                    }

                    Section {
                        TextField(bookDockText("测试词"), text: $word)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                        Button(bookDockText("测试预览")) { submit(preview: true) }
                            .disabled(word.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                        if let output {
                            if output.markup != nil {
                                DictionaryResultView(output: output, word: word)
                                    .frame(height: 240)
                                    .listRowInsets(EdgeInsets())
                            } else {
                                DictionaryResultView(output: output, word: word)
                                    .frame(minHeight: output.result.link != nil ? 96 : 120)
                            }
                        }
                    } header: {
                        Text(bookDockText("测试预览"))
                    } footer: {
                        if let ms = output?.result.elapsedMs {
                            Text("\(ms) ms")
                        }
                    }
                }

                if store.owner && item?.local != true {
                    ResourceSharingSection(isShared: $shared)
                }
            }
            .disabled(busy)
            .overlay { if busy { ProgressView() } }
            .navigationTitle(item == nil ? bookDockText("新建在线词典") : bookDockText("编辑词典"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(bookDockText("取消")) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("保存")) { submit(preview: false) }.disabled(busy)
                }
            }
            .sheet(isPresented: $expanded) {
                NavigationStack {
                    code.padding()
                        .navigationTitle("JSON")
                        .navigationBarTitleDisplayMode(.inline)
                        .toolbar {
                            ToolbarItem(placement: .confirmationAction) {
                                Button(bookDockText("完成")) { expanded = false }
                            }
                        }
                }
            }
            .onChange(of: [json, word, url, String(external), String(relay)]) { output = nil; error = nil }
            .onDisappear { operation?.cancel() }
        }
    }

    private var code: some View {
        TextEditor(text: $json)
            .font(.system(.footnote, design: .monospaced))
            .textInputAutocapitalization(.never)
            .autocorrectionDisabled()
            .keyboardType(.asciiCapable)
            .accessibilityLabel("JSON")
    }

    private func format() {
        do {
            let value = try JSONSerialization.jsonObject(with: Data(json.utf8))
            json = String(decoding: try JSONSerialization.data(withJSONObject: value, options: [.prettyPrinted, .withoutEscapingSlashes]), as: UTF8.self)
            error = nil
        } catch { self.error = BookDockServer.userFacingMessage(for: error) }
    }

    private func submit(preview: Bool) {
        busy = true
        error = nil
        output = nil
        operation = Task {
            defer { busy = false }
            do {
                var title = name.trimmingCharacters(in: .whitespacesAndNewlines)
                var file: DictionaryRuleFile?
                if editable {
                    let rule: Any
                    if external { rule = ["kind": "external", "url": url.trimmingCharacters(in: .whitespacesAndNewlines)] }
                    else {
                        let raw = try JSONSerialization.jsonObject(with: Data(json.utf8))
                        if let envelope = raw as? [String: Any], envelope["rule"] != nil {
                            guard let parsed = try await store.parse(Data(json.utf8)).first else { throw DictionaryFailure.invalid }
                            if title.isEmpty { title = parsed.name }
                            rule = parsed.rule.json
                        } else { rule = raw }
                    }
                    let data = try JSONSerialization.data(withJSONObject: [
                        "version": 1, "name": preview && title.isEmpty ? "Preview" : title, "rule": rule
                    ])
                    file = try await store.parse(data).first
                    guard file?.fields["kind"] as? String == (external ? "external" : "online") else { throw DictionaryFailure.invalid }
                }
                if preview, let file {
                    let start = Date()
                    let engine = DictionaryEngine()
                    var result: DictionaryResult
                    if relay && !external, let server = store.server {
                        result = try await server.readingMutation("POST", ["dictionaries", "rules", "test"], ["rule": file.rule.json, "word": word])
                    } else {
                        result = try await engine.direct(file.rule, word: word, instance: store.server?.baseURL) { _ in }
                    }
                    result.elapsedMs = Int(Date().timeIntervalSince(start) * 1000)
                    let rendered = try await DictionaryOutput(result, engine: engine, mdx: false)
                    try store.check()
                    output = rendered
                } else {
                    guard !title.isEmpty, title.utf16.count <= 100 else { throw DictionaryFailure.invalid }
                    try await store.save(item, name: title, file: file, shared: shared, relay: relay && !external)
                    try store.check()
                    dismiss()
                }
            } catch { if !Task.isCancelled { self.error = BookDockServer.userFacingMessage(for: error) } }
        }
    }
}

#Preview("Dictionary editor – Online JSON") {
    DictionaryRuleEditor(store: DictionaryStore(nil), item: nil)
}

#Preview("Dictionary editor – External Link") {
    let store = DictionaryStore(nil)
    let item = DictionaryItem(id: "device-ext", name: "Merriam-Webster", kind: "external", enabled: true, domain: "merriam-webster.com")
    store.library.items = [item]
    store.library.rules[item.id] = DictionaryRuleFile(
        name: item.name,
        rule: .object(["kind": .string("external"), "url": .string("https://www.merriam-webster.com/dictionary/{{word}}")])
    )
    return DictionaryRuleEditor(store: store, item: item)
}

#Preview("Dictionary editor – Device MDX") {
    let store = DictionaryStore(nil)
    let item = DictionaryItem(id: "device-mdx", name: "Oxford Advanced", kind: "mdx", enabled: true, fileNames: ["oald.mdx", "oald.mdd"])
    return DictionaryRuleEditor(store: store, item: item)
}
