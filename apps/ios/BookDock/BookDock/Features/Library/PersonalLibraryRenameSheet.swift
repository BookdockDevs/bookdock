import SwiftUI

struct PersonalLibraryRenameSheet: View {
    @Environment(\.dismiss) private var dismiss
    @State private var name: String
    @State private var saving = false
    @State private var errorMessage: String?

    private let originalName: String
    private let onSave: (String) async throws -> Void

    init(name: String, onSave: @escaping (String) async throws -> Void) {
        _name = State(initialValue: name)
        originalName = name
        self.onSave = onSave
    }

    private var trimmedName: String {
        name.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var canSave: Bool {
        !saving && !trimmedName.isEmpty && trimmedName.utf16.count <= 64 && trimmedName != originalName
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField(bookDockText("书库名称"), text: $name)
                        .disabled(saving)
                        .submitLabel(.done)
                        .onSubmit(save)
                        .onChange(of: name) { errorMessage = nil }
                } footer: {
                    if trimmedName.utf16.count > 64 {
                        Text(bookDockText("书库名称最多 64 个字符。"))
                    } else if let errorMessage {
                        Text(errorMessage)
                            .foregroundStyle(.red)
                    }
                }
            }
            .navigationTitle(bookDockText("重命名个人书库"))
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
                        Button(bookDockText("保存"), action: save)
                            .disabled(!canSave)
                    }
                }
            }
        }
        .tint(.blue)
        .interactiveDismissDisabled(saving)
    }

    private func save() {
        guard canSave else { return }
        let updatedName = trimmedName
        saving = true
        errorMessage = nil
        Task {
            defer { saving = false }
            do {
                try await onSave(updatedName)
                dismiss()
            } catch is CancellationError {
                dismiss()
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }
}

#if DEBUG
#Preview("重命名个人书库") {
    PersonalLibraryRenameSheet(name: "周末书房") { _ in }
}
#endif
