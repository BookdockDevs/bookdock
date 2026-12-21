import SwiftUI

struct MetadataVariablesSheet: View {
    let source: PersonalMetadataSource
    let server: BookDockServer?
    var previewConfiguration: PersonalSourceConfiguration? = nil
    let onSave: () async -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var devicePackage: DevicePersonalMetadataPackage?
    @State private var configuration: PersonalSourceConfiguration?
    @State private var edits: [String: String] = [:]
    @State private var clearing: Set<String> = []
    @State private var error: String?
    @State private var saving = false

    var body: some View {
        NavigationStack {
            Form {
                if let configuration {
                    ForEach(configuration.variables) { variable in
                        Section {
                            let input = Binding(get: { edits[variable.key] ?? configuration.values[variable.key] ?? "" }, set: {
                                edits[variable.key] = $0
                                clearing.remove(variable.key)
                            })
                            if variable.secret == true {
                                SecureField(configuration.secrets[variable.key] == true ? bookDockText("已配置") : variable.label, text: input)
                            } else {
                                TextField(variable.default ?? variable.label, text: input)
                            }
                            if configuration.values[variable.key] != nil || configuration.secrets[variable.key] == true {
                                Button(bookDockText("清除"), role: .destructive) {
                                    clearing.insert(variable.key)
                                    edits[variable.key] = ""
                                }
                                .disabled(clearing.contains(variable.key))
                            }
                        } header: {
                            Text(variable.label)
                        } footer: {
                            if let description = variable.description { Text(description) }
                        }
                    }
                } else if error == nil {
                    ProgressView()
                }
                if let error { Text(error).foregroundStyle(.red) }
            }
            .navigationTitle(source.name)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(bookDockText("取消")) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("保存")) { Task { await save() } }
                        .disabled(saving || edits.isEmpty && clearing.isEmpty)
                }
            }
        }
        .task {
            if let previewConfiguration {
                configuration = previewConfiguration
                return
            }
            do {
                if let server {
                    configuration = try await server.metadataSourceVariables(source.id)
                } else {
                    let variables = source.variables ?? []
                    let package = try DevicePersonalMetadataPackage.load(source.id)
                    devicePackage = package
                    let values = package.overrides
                    let secretKeys = Set(variables.filter { $0.secret == true }.map(\.key))
                    configuration = PersonalSourceConfiguration(sourceId: source.id, variables: variables,
                        values: values.filter { !secretKeys.contains($0.key) },
                        secrets: Dictionary(uniqueKeysWithValues: secretKeys.map { ($0, values[$0] != nil) }))
                }
            } catch { self.error = BookDockServer.userFacingMessage(for: error) }
        }
    }

    private func save() async {
        guard !saving else { return }
        saving = true
        defer { saving = false }
        do {
            let values = edits.filter { !clearing.contains($0.key) && !$0.value.isEmpty }
            guard values.values.allSatisfy({ $0.utf16.count <= 2000 }) else { throw DeviceMetadataError.invalidInput }
            if let server, let account = server.account {
                try await server.saveMetadataSourceVariables(source.id, values: values, clearing: clearing)
                MetadataSecrets.clear(scope: MetadataSecrets.accountScope(account), id: "personal:" + source.id)
            } else if let devicePackage, server == nil {
                var current = devicePackage.overrides
                for key in clearing { current.removeValue(forKey: key) }
                current.merge(values) { _, value in value }
                try devicePackage.saveOverrides(current)
            } else {
                throw DeviceMetadataError.unavailable
            }
            await onSave()
            dismiss()
        } catch { self.error = BookDockServer.userFacingMessage(for: error) }
    }
}

#Preview("刮削源 · 配置") {
    MetadataVariablesSheet(
        source: PersonalMetadataSource(sourceId: "example", name: "Example", version: "1.0.0", description: nil,
                                       author: nil, repository: nil, originType: .zip, originRef: nil,
                                       gitRef: nil, gitCommit: nil, hasIcon: false, hasDetail: false,
                                       createdAt: 0, variables: [.init(key: "endpoint", label: "Endpoint", description: nil,
                                                                        required: true, secret: false, default: "https://example.com")]),
        server: nil,
        previewConfiguration: .init(sourceId: "example",
                                    variables: [.init(key: "endpoint", label: "Endpoint", description: nil,
                                                      required: true, secret: false, default: "https://example.com")],
                                    values: [:], secrets: [:]),
        onSave: {}
    )
}
