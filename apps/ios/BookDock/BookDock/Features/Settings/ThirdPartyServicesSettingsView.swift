import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct ThirdPartyServicesSettingsView: View {
    fileprivate struct ServiceDescriptor: Identifiable {
        let id: String
        let title: String
        let assetName: String
        let helpURL: URL
    }

    @Bindable var model: AppModel
    @State private var config: MetadataLookupConfiguration?
    @State private var personalSources: [PersonalMetadataSource] = []
    @State private var sourceIcons: [String: UIImage] = [:]
    @State private var loading = false
    @State private var sourcesLoaded = false
    @State private var sourcesLoadError: String?
    @State private var editingService: ServiceDescriptor?
    @State private var editingLocalService: ServiceDescriptor?
    @State private var localServicesRevision = 0
    @State private var showGitHubInstall = false
    @State private var githubURLText = ""
    @State private var showZipImporter = false
    @State private var installingSource = false
    @State private var deletingSource: PersonalMetadataSource?
    @State private var errorMessage: String?

    private let isPreviewSeeded: Bool

    private var services: [ServiceDescriptor] {
        [
            ServiceDescriptor(
                id: "weread",
                title: bookDockText("微信读书"),
                assetName: "metadata-weread",
                helpURL: URL(string: "https://weread.qq.com/r/weread-skills")!
            ),
            ServiceDescriptor(
                id: "googlebooks",
                title: "Google Books",
                assetName: "metadata-googlebooks",
                helpURL: URL(string: "https://developers.google.com/books/docs/v1/using#APIKey")!
            )
        ]
    }

    init(model: AppModel) {
        self.model = model
        self.isPreviewSeeded = false
    }

    fileprivate init(
        model: AppModel,
        previewConfig: MetadataLookupConfiguration?,
        previewSources: [PersonalMetadataSource]
    ) {
        self.model = model
        self.isPreviewSeeded = true
        _config = State(initialValue: previewConfig)
        _personalSources = State(initialValue: previewSources)
        _sourcesLoaded = State(initialValue: true)
    }

    var body: some View {
        List {
            if model.isConnected || isPreviewSeeded {
                servicesSection
                sourcesSection
            }
            localServicesSection
                .id(localServicesRevision)
        }
        .listStyle(.insetGrouped)
        .navigationTitle(bookDockText("三方服务"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if model.isConnected || isPreviewSeeded {
                ToolbarItem(placement: .topBarTrailing) {
                    Menu {
                        Button {
                            githubURLText = ""
                            showGitHubInstall = true
                        } label: {
                            Label(bookDockText("从 GitHub 安装"), systemImage: "link")
                        }
                        Button {
                            showZipImporter = true
                        } label: {
                            Label(bookDockText("从 ZIP 安装"), systemImage: "doc.zipper")
                        }
                    } label: {
                        if installingSource {
                            ProgressView()
                        } else {
                            Label(bookDockText("添加刮削源"), systemImage: "plus")
                        }
                    }
                    .disabled(installingSource)
                }
            }
        }
        .task {
            if !isPreviewSeeded {
                await loadData()
            }
        }
        .refreshable {
            if !isPreviewSeeded {
                await loadData(force: true)
            }
        }
        .sheet(item: $editingService) { service in
            ServiceAPIKeySheet(
                model: model,
                service: service,
                isConfigured: isConfigured(service.id),
                maskedKey: maskedKey(service.id)
            ) { updated in
                config = updated
            }
            .presentationDetents([.medium, .large])
            .presentationDragIndicator(.visible)
        }
        .sheet(item: $editingLocalService) { service in
            if let provider = DeviceMetadataLookup.Provider(rawValue: service.id) {
                DeviceServiceAPIKeySheet(service: service, provider: provider) {
                    localServicesRevision += 1
                }
                .presentationDetents([.medium, .large])
                .presentationDragIndicator(.visible)
            }
        }
        .alert(bookDockText("从 GitHub 安装"), isPresented: $showGitHubInstall) {
            TextField("https://github.com/...", text: $githubURLText)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .keyboardType(.URL)
            Button(bookDockText("安装")) {
                Task { await installFromGitHub() }
            }
            Button(bookDockText("取消"), role: .cancel) {}
        } message: {
            Text(bookDockText("输入个人刮削源的 GitHub 仓库地址。"))
        }
        .fileImporter(isPresented: $showZipImporter, allowedContentTypes: [.zip]) { result in
            Task { await handleZipImport(result) }
        }
        .confirmationDialog(
            bookDockText("移除刮削源？"),
            isPresented: Binding(get: { deletingSource != nil }, set: { if !$0 { deletingSource = nil } }),
            titleVisibility: .visible,
            presenting: deletingSource
        ) { source in
            Button(bookDockText("移除"), role: .destructive) {
                Task { await removeSource(source) }
            }
            Button(bookDockText("取消"), role: .cancel) {}
        } message: { source in
            Text(String(format: bookDockText("移除「%@」后将无法继续使用该个人刮削源。"), source.name))
        }
        .alert(bookDockText("操作失败"), isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
            Button(bookDockText("好"), role: .cancel) {}
        } message: {
            Text(errorMessage ?? "")
        }
    }

    private var resolvedConfig: MetadataLookupConfiguration? {
        config ?? model.server?.cachedMetadataConfigurationValue
    }

    private var resolvedSources: [PersonalMetadataSource] {
        if sourcesLoaded { return personalSources }
        return model.server?.cachedMetadataSourcesValue ?? personalSources
    }

    private var hasResolvedSources: Bool {
        sourcesLoaded || model.server?.cachedMetadataSourcesValue != nil
    }

    private func resolvedIcon(for sourceID: String) -> UIImage? {
        if let img = sourceIcons[sourceID] { return img }
        guard let data = model.server?.cachedMetadataSourceIconValue(sourceID) else { return nil }
        return UIImage(data: data)
    }

    private var servicesSection: some View {
        Section {
            ForEach(services) { service in
                let configured = isConfigured(service.id)
                Button {
                    editingService = service
                } label: {
                    HStack(spacing: 12) {
                        ZStack {
                            Color(.tertiarySystemFill)
                            Image(service.assetName)
                                .resizable()
                                .scaledToFit()
                                .padding(service.id == "googlebooks" ? 5 : 4)
                        }
                        .frame(width: 32, height: 32)
                        .clipShape(RoundedRectangle(cornerRadius: 7, style: .continuous))

                        Text(service.title)
                            .foregroundStyle(.primary)
                        Spacer()
                        Text(resolvedConfig == nil ? bookDockText("读取中…") : bookDockText(configured ? "已配置" : "未配置"))
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                        Image(systemName: "chevron.right")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.tertiary)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        } header: {
            Text(bookDockText("API 密钥"))
        }
    }

    private var localServicesSection: some View {
        Section {
            ForEach(services) { service in
                if let provider = DeviceMetadataLookup.Provider(rawValue: service.id) {
                    let configured = DeviceMetadataCredentials.hasKey(for: provider)
                    Button {
                        editingLocalService = service
                    } label: {
                        HStack(spacing: 12) {
                            ZStack {
                                Color(.tertiarySystemFill)
                                Image(service.assetName)
                                    .resizable()
                                    .scaledToFit()
                                    .padding(service.id == "googlebooks" ? 5 : 4)
                            }
                            .frame(width: 32, height: 32)
                            .clipShape(RoundedRectangle(cornerRadius: 7, style: .continuous))

                            Text(service.title)
                                .foregroundStyle(.primary)
                            Spacer()
                            Text(bookDockText(configured ? "已配置" : "未配置"))
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                            Image(systemName: "chevron.right")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.tertiary)
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }
        } header: {
            Text(bookDockText("本机刮削"))
        } footer: {
            Text(bookDockText("未连接服务器时用于刮削本机书籍，密钥仅保存在本机钥匙串。"))
        }
    }

    private var sourcesSection: some View {
        Section {
            if !hasResolvedSources && sourcesLoadError == nil {
                DelayedLoadingView(active: true) {
                    ProgressView()
                        .frame(maxWidth: .infinity, alignment: .center)
                }
            } else if hasResolvedSources && resolvedSources.isEmpty && sourcesLoadError == nil {
                ContentUnavailableView {
                    Label(bookDockText("暂无个人刮削源"), systemImage: "puzzlepiece.extension")
                } description: {
                    Text(bookDockText("点击右上角添加来自 GitHub 或 ZIP 的自定义刮削源。"))
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 8)
            } else {
                ForEach(resolvedSources) { source in
                    HStack(spacing: 12) {
                        sourceIconView(for: source)
                            .frame(width: 32, height: 32)
                            .clipShape(RoundedRectangle(cornerRadius: 7, style: .continuous))

                        VStack(alignment: .leading, spacing: 2) {
                            HStack(spacing: 6) {
                                Text(source.name)
                                    .font(.body.weight(.medium))
                                Text("v\(source.version)")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            if let desc = source.description, !desc.isEmpty {
                                Text(desc)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }
                        }

                        Spacer()
                    }
                    .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                        Button(role: .destructive) {
                            deletingSource = source
                        } label: {
                            Label(bookDockText("移除"), systemImage: "trash")
                        }
                    }
                    .contextMenu {
                        Button(role: .destructive) {
                            deletingSource = source
                        } label: {
                            Label(bookDockText("移除"), systemImage: "trash")
                        }
                    }
                }
            }
            if let sourcesLoadError {
                HStack {
                    Text(sourcesLoadError).font(.footnote).foregroundStyle(.secondary)
                    Spacer()
                    Button(bookDockText("重试")) { Task { await loadData(force: true) } }
                        .buttonStyle(.borderless)
                        .disabled(loading)
                }
            }
        } header: {
            Text(bookDockText("刮削源"))
        }
    }

    @ViewBuilder
    private func sourceIconView(for source: PersonalMetadataSource) -> some View {
        if let icon = resolvedIcon(for: source.sourceId) {
            Image(uiImage: icon)
                .resizable()
                .scaledToFill()
        } else {
            ZStack {
                Color(.tertiarySystemFill)
                Image(systemName: "puzzlepiece.extension")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
    }

    private func isConfigured(_ id: String) -> Bool {
        switch id {
        case "weread": return resolvedConfig?.weread == true
        case "googlebooks": return resolvedConfig?.googlebooks == true
        default: return false
        }
    }

    private func maskedKey(_ id: String) -> String? {
        switch id {
        case "weread": return resolvedConfig?.keys?.weread
        case "googlebooks": return resolvedConfig?.keys?.googlebooks
        default: return nil
        }
    }

    private func loadData(force: Bool = false) async {
        guard let server = model.server, !loading else { return }
        loading = true
        defer { loading = false }

        async let cfg = server.cachedMetadataConfiguration(force: force)
        async let list = server.cachedMetadataSources(force: force)
        do {
            let sources = try await list
            guard model.server === server, !Task.isCancelled else { return }
            personalSources = sources
            sourcesLoaded = true
            sourcesLoadError = nil
            for source in personalSources where source.hasIcon {
                if let cached = server.cachedMetadataSourceIconValue(source.sourceId),
                   let image = UIImage(data: cached) {
                    sourceIcons[source.sourceId] = image
                }
                Task {
                    if let data = try? await server.cachedMetadataSourceIcon(source.sourceId, force: force),
                       model.server === server, personalSources.contains(where: { $0.sourceId == source.sourceId }),
                       let image = UIImage(data: data) {
                        sourceIcons[source.sourceId] = image
                    }
                }
            }
        } catch is CancellationError {
            return
        } catch {
            guard model.server === server, !Task.isCancelled else { return }
            if (error as? ServerError)?.deniesAccess == true {
                personalSources = []
                sourceIcons = [:]
                sourcesLoaded = false
            }
            sourcesLoadError = BookDockServer.userFacingMessage(for: error)
        }
        do {
            let configuration = try await cfg
            if model.server === server, !Task.isCancelled { config = configuration }
        } catch is CancellationError {
            return
        } catch {
            guard model.server === server, !Task.isCancelled else { return }
            if (error as? ServerError)?.deniesAccess == true { config = nil }
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func installFromGitHub() async {
        let trimmed = githubURLText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let url = URL(string: trimmed), let server = model.server else {
            errorMessage = bookDockText("请输入有效的 GitHub 地址。")
            return
        }
        installingSource = true
        defer { installingSource = false }
        do {
            let installed = try await server.installMetadataSource(githubURL: url)
            personalSources.removeAll { $0.sourceId == installed.sourceId }
            personalSources.append(installed)
            if installed.hasIcon, let data = try? await server.metadataSourceIcon(installed.sourceId),
               let image = UIImage(data: data) {
                sourceIcons[installed.sourceId] = image
            }
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func handleZipImport(_ result: Result<URL, Error>) async {
        guard let server = model.server else { return }
        let fileURL: URL
        do {
            fileURL = try result.get()
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
            return
        }
        let access = fileURL.startAccessingSecurityScopedResource()
        defer { if access { fileURL.stopAccessingSecurityScopedResource() } }

        installingSource = true
        defer { installingSource = false }
        do {
            let installed = try await server.installMetadataSource(zip: fileURL)
            personalSources.removeAll { $0.sourceId == installed.sourceId }
            personalSources.append(installed)
            if installed.hasIcon, let data = try? await server.metadataSourceIcon(installed.sourceId),
               let image = UIImage(data: data) {
                sourceIcons[installed.sourceId] = image
            }
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func removeSource(_ source: PersonalMetadataSource) async {
        guard let server = model.server else { return }
        do {
            try await server.removeMetadataSource(source.sourceId)
            personalSources.removeAll { $0.sourceId == source.sourceId }
            sourceIcons.removeValue(forKey: source.sourceId)
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }
}

private struct ServiceAPIKeySheet: View {
    @Bindable var model: AppModel
    let service: ThirdPartyServicesSettingsView.ServiceDescriptor
    let isConfigured: Bool
    let maskedKey: String?
    let onUpdated: (MetadataLookupConfiguration) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var apiKey = ""
    @State private var revealKey = false
    @State private var testing = false
    @State private var saving = false
    @State private var testFeedback: (ok: Bool, text: String)?
    @State private var errorMessage: String?

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    if isConfigured, let maskedKey, !maskedKey.isEmpty {
                        LabeledContent(bookDockText("当前密钥")) {
                            Text(maskedKey)
                                .font(.subheadline.monospaced())
                                .foregroundStyle(.secondary)
                        }
                    }
                    HStack(spacing: 8) {
                        if revealKey {
                            TextField(bookDockText("输入新 API 密钥"), text: $apiKey)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                        } else {
                            SecureField(bookDockText("输入新 API 密钥"), text: $apiKey)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                        }
                        Button {
                            revealKey.toggle()
                        } label: {
                            Image(systemName: revealKey ? "eye.slash" : "eye")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                    }
                } footer: {
                    Link(destination: service.helpURL) {
                        HStack(spacing: 3) {
                            Text(bookDockText("查看获取方式"))
                            Image(systemName: "arrow.up.right")
                                .font(.caption2)
                        }
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    }
                    .padding(.top, 2)
                }

                Section {
                    Button {
                        Task { await testConnection() }
                    } label: {
                        HStack {
                            Text(bookDockText("测试连接"))
                            Spacer()
                            if testing {
                                ProgressView()
                                    .controlSize(.small)
                            }
                        }
                    }
                    .disabled(testing || saving || (apiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !isConfigured))
                } footer: {
                    if let testFeedback {
                        Label(
                            testFeedback.text,
                            systemImage: testFeedback.ok ? "checkmark.circle.fill" : "xmark.circle.fill"
                        )
                        .font(.footnote)
                        .foregroundStyle(testFeedback.ok ? .green : .red)
                    }
                }

                if isConfigured {
                    Section {
                        Button(bookDockText("清除密钥"), role: .destructive) {
                            Task { await saveKey(nil) }
                        }
                        .disabled(saving || testing)
                    }
                }
            }
            .navigationTitle(service.title)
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
                        let trimmed = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
                        Task { await saveKey(trimmed) }
                    }
                    .fontWeight(.semibold)
                    .disabled(saving || testing || apiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
            .alert(bookDockText("操作失败"), isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
                Button(bookDockText("好"), role: .cancel) {}
            } message: {
                Text(errorMessage ?? "")
            }
        }
    }

    private func testConnection() async {
        guard let server = model.server else { return }
        testing = true
        defer { testing = false }
        let trimmed = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        do {
            let ok = try await server.testMetadataConnection(provider: service.id, key: trimmed.isEmpty ? nil : trimmed)
            testFeedback = (ok, bookDockText(ok ? "连接成功" : "连接失败"))
        } catch {
            testFeedback = (false, BookDockServer.userFacingMessage(for: error))
        }
    }

    private func saveKey(_ key: String?) async {
        guard let server = model.server else { return }
        saving = true
        defer { saving = false }
        do {
            let updated = try await server.updateMetadataConfiguration(provider: service.id, key: key)
            onUpdated(updated)
            dismiss()
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }
}

private struct DeviceServiceAPIKeySheet: View {
    let service: ThirdPartyServicesSettingsView.ServiceDescriptor
    let provider: DeviceMetadataLookup.Provider
    let onUpdated: () -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var apiKey = ""
    @State private var revealKey = false
    @State private var testing = false
    @State private var saving = false
    @State private var testFeedback: (ok: Bool, text: String)?
    @State private var errorMessage: String?
    private let isConfigured: Bool
    private let maskedKey: String?

    init(service: ThirdPartyServicesSettingsView.ServiceDescriptor, provider: DeviceMetadataLookup.Provider, onUpdated: @escaping () -> Void) {
        self.service = service
        self.provider = provider
        self.onUpdated = onUpdated
        self.isConfigured = DeviceMetadataCredentials.hasKey(for: provider)
        self.maskedKey = DeviceMetadataCredentials.maskedKey(for: provider)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    if isConfigured, let maskedKey, !maskedKey.isEmpty {
                        LabeledContent(bookDockText("当前密钥")) {
                            Text(maskedKey)
                                .font(.subheadline.monospaced())
                                .foregroundStyle(.secondary)
                        }
                    }
                    HStack(spacing: 8) {
                        if revealKey {
                            TextField(bookDockText("输入新 API 密钥"), text: $apiKey)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                        } else {
                            SecureField(bookDockText("输入新 API 密钥"), text: $apiKey)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                        }
                        Button {
                            revealKey.toggle()
                        } label: {
                            Image(systemName: revealKey ? "eye.slash" : "eye")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                    }
                } footer: {
                    VStack(alignment: .leading, spacing: 6) {
                        Link(destination: service.helpURL) {
                            HStack(spacing: 3) {
                                Text(bookDockText("查看获取方式"))
                                Image(systemName: "arrow.up.right")
                                    .font(.caption2)
                            }
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                        }
                        Text(bookDockText("密钥仅保存在本机钥匙串，用于未连接服务器时的本机刮削。"))
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                    .padding(.top, 2)
                }

                Section {
                    Button {
                        Task { await testConnection() }
                    } label: {
                        HStack {
                            Text(bookDockText("测试连接"))
                            Spacer()
                            if testing {
                                ProgressView()
                                    .controlSize(.small)
                            }
                        }
                    }
                    .disabled(testing || saving || (apiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !isConfigured))
                } footer: {
                    if let testFeedback {
                        Label(
                            testFeedback.text,
                            systemImage: testFeedback.ok ? "checkmark.circle.fill" : "xmark.circle.fill"
                        )
                        .font(.footnote)
                        .foregroundStyle(testFeedback.ok ? .green : .red)
                    }
                }

                if isConfigured {
                    Section {
                        Button(bookDockText("清除密钥"), role: .destructive) {
                            Task { await saveKey(nil) }
                        }
                        .disabled(saving || testing)
                    }
                }
            }
            .navigationTitle(service.title)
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
                        let trimmed = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
                        Task { await saveKey(trimmed) }
                    }
                    .fontWeight(.semibold)
                    .disabled(saving || testing || apiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
            .alert(bookDockText("操作失败"), isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
                Button(bookDockText("好"), role: .cancel) {}
            } message: {
                Text(errorMessage ?? "")
            }
        }
    }

    private func testConnection() async {
        guard !testing else { return }
        testing = true
        defer { testing = false }
        let trimmed = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        do {
            let ok = try await DeviceMetadataLookup.shared.testConnection(
                provider: provider,
                key: trimmed.isEmpty ? nil : trimmed
            )
            testFeedback = (ok, bookDockText(ok ? "连接成功" : "连接失败"))
        } catch {
            testFeedback = (false, BookDockServer.userFacingMessage(for: error))
        }
    }

    private func saveKey(_ key: String?) async {
        guard !saving else { return }
        saving = true
        defer { saving = false }
        do {
            try DeviceMetadataCredentials.setKey(key, for: provider)
            onUpdated()
            dismiss()
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }
}

#if DEBUG
#Preview("三方服务") {
    let config = MetadataLookupConfiguration(
        googlebooks: false,
        weread: true,
        keys: .init(googlebooks: nil, weread: "sk-••••••1234")
    )
    let sources = [
        PersonalMetadataSource(
            sourceId: "sample-source",
            name: "番茄小说元数据",
            version: "1.2.0",
            description: "自定义网文信息与封面检索源",
            author: "BookDock",
            repository: "https://github.com/example/fanqie-source",
            originType: .github,
            originRef: "https://github.com/example/fanqie-source",
            gitRef: "main",
            gitCommit: nil,
            hasIcon: false,
            hasDetail: true,
            createdAt: 1_700_000_000_000
        )
    ]
    return NavigationStack {
        ThirdPartyServicesSettingsView(model: .preview(), previewConfig: config, previewSources: sources)
    }
}

#Preview("三方服务 – 空") {
    NavigationStack {
        ThirdPartyServicesSettingsView(model: .preview(), previewConfig: nil, previewSources: [])
    }
}
#endif
