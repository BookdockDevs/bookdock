import SwiftUI

struct DirectoryValueEditor: View {
    let title: String
    let fieldLabel: String
    let parentOptions: [ServerCategory]?
    let indicatesSave: Bool
    let onSave: (String, [String]?) async throws -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var name: String
    @State private var parent: [String]?
    @State private var saving = false
    @State private var error: String?

    init(title: String, fieldLabel: String, parentOptions: [ServerCategory]? = nil, indicatesSave: Bool = true,
         name: String, parent: [String]? = nil, onSave: @escaping (String, [String]?) async throws -> Void) {
        self.title = title
        self.fieldLabel = fieldLabel
        self.parentOptions = parentOptions
        self.indicatesSave = indicatesSave
        self.onSave = onSave
        _name = State(initialValue: name)
        _parent = State(initialValue: parent)
    }

    private var trimmedName: String { name.trimmingCharacters(in: .whitespacesAndNewlines) }
    private var canSave: Bool { !saving && !trimmedName.isEmpty && trimmedName.utf16.count <= 100 }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField(fieldLabel, text: $name)
                    if let parentOptions {
                        Picker(bookDockText("父级分类"), selection: $parent) {
                            Text(bookDockText("一级分类")).tag(nil as [String]?)
                            ForEach(parentOptions) { category in
                                Text(category.name).tag(Optional(category.path))
                            }
                        }
                    }
                } footer: {
                    if trimmedName.utf16.count > 100 {
                        Text(bookDockText("名称最多 100 个字符。"))
                    } else if let error {
                        Text(error).foregroundStyle(.red)
                    }
                }
                .disabled(saving)
            }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) { dismiss() }
                        .disabled(saving)
                }
                ToolbarItem(placement: .confirmationAction) {
                    if saving {
                        ProgressView()
                    } else {
                        Button(bookDockText(indicatesSave ? "保存" : "选择"), action: submit)
                            .tint(.blue)
                            .disabled(!canSave)
                    }
                }
            }
        }
        .tint(.primary)
        .interactiveDismissDisabled(saving)
    }

    private func submit() {
        guard canSave else { return }
        saving = true
        error = nil
        let value = trimmedName
        let parentPath = parent
        Task {
            defer { saving = false }
            do {
                try await onSave(value, parentPath)
                dismiss()
            } catch is CancellationError {
                dismiss()
            } catch {
                self.error = BookDockServer.userFacingMessage(for: error)
            }
        }
    }
}

#if DEBUG
#Preview("分类编辑") {
    DirectoryValueEditor(title: "编辑分类", fieldLabel: "分类名称", parentOptions: [], name: "小说") { _, _ in }
}
#endif
