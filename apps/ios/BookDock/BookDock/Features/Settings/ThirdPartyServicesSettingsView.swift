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
    @State private var editingVariables: PersonalMetadataSource?
    @State private var deviceSources = DevicePersonalMetadataPackage.list()
    @State private var transferring: ServiceDescriptor?
    @State private var publishingSource: PersonalMetadataSource?
    @State private var personalSources: [PersonalMetadataSource] = []
    @State private var sourceIcons: [String: UIImage] = [:]
    @State private var loading = false
    @State private var sourcesLoaded = false
    @State private var sourcesLoadError: String?
    @State private var editingService: ServiceDescriptor?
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

    private var usesServer: Bool {
        model.isConnected || isPreviewSeeded
    }

    var body: some View {
        List {
            servicesSection
                .id(usesServer ? "server" : "local-\(localServicesRevision)")
            sourcesSection
        }
        .listStyle(.insetGrouped)
        .navigationTitle(bookDockText("三方服务"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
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
        .task(id: model.server?.account) {
            if !isPreviewSeeded {
                editingService = nil
                editingVariables = nil
                config = nil
                personalSources = []
                sourceIcons = [:]
                sourcesLoaded = false
                deviceSources = DevicePersonalMetadataPackage.list()
            }
            if !isPreviewSeeded && model.isConnected {
                await loadData()
            }
        }
        .refreshable {
            if !isPreviewSeeded && model.isConnected {
                await loadData(force: true, userInitiated: true)
            }
        }
        .sheet(item: $editingService) { service in
            ServiceAPIKeySheet(
                model: model,
                service: service,
                usesServer: editsAccountKey(service.id),
                targetAccount: model.server?.account,
                isConfigured: serviceConfigured(service.id),
                maskedKey: serviceMaskedKey(service.id)
            ) { updated in
                if let updated {
                    config = updated
                } else {
                    localServicesRevision += 1
                }
            }
            .presentationDetents([.medium, .large])
            .presentationDragIndicator(.visible)
        }
        .sheet(item: $editingVariables) { source in
            MetadataVariablesSheet(
                source: source,
                server: isDeviceSource(source.id) ? nil : model.server
            ) { await loadData(force: true) }
        }
        .confirmationDialog(bookDockText(transferring.map { isConfigured($0.id) } == true ? "使用账号配置" : "上传到服务器"), isPresented: Binding(
            get: { transferring != nil || publishingSource != nil },
            set: { if !$0 { transferring = nil; publishingSource = nil } }
        ), titleVisibility: .visible) {
            Button(bookDockText(transferring.map { isConfigured($0.id) } == true ? "使用账号密钥" : "上传到服务器")) {
                let key = transferring
                let source = publishingSource
                Task {
                    if let key { await transferKey(key) }
                    if let source { await transferSource(source) }
                }
            }
            Button(bookDockText("取消"), role: .cancel) {}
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
        let activeDeviceSources = deviceSources.filter { isDeviceSource($0.id) }
        let ids = Set(activeDeviceSources.map(\.id))
        return activeDeviceSources + accountSources.filter { !ids.contains($0.id) }
    }

    private var accountSources: [PersonalMetadataSource] {
        sourcesLoaded ? personalSources : (model.server?.cachedMetadataSourcesValue ?? personalSources)
    }

    private func isDeviceSource(_ id: String) -> Bool {
        deviceSources.contains { $0.id == id }
            && MetadataSourceOwner.usesDeviceSource(id, account: model.server?.account, accountSources: accountSources)
    }

    private func editsAccountKey(_ id: String) -> Bool {
        guard usesServer, let provider = DeviceMetadataLookup.Provider(rawValue: id) else { return false }
        return !MetadataSourceOwner.usesDeviceKey(provider, account: model.server?.account)
    }

    private var hasResolvedSources: Bool {
        !usesServer || sourcesLoaded || model.server?.cachedMetadataSourcesValue != nil
    }

    private func resolvedIcon(for sourceID: String) -> UIImage? {
        if isDeviceSource(sourceID), let data = (try? DevicePersonalMetadataPackage.load(sourceID))?.icon {
            return UIImage(data: data)
        }
        if let img = sourceIcons[sourceID] { return img }
        guard let data = model.server?.cachedMetadataSourceIconValue(sourceID) else { return nil }
        return UIImage(data: data)
    }

    private func serviceConfigured(_ id: String) -> Bool {
        if editsAccountKey(id) { return isConfigured(id) }
        guard let provider = DeviceMetadataLookup.Provider(rawValue: id) else { return false }
        return DeviceMetadataCredentials.hasKey(for: provider)
    }

    private func serviceMaskedKey(_ id: String) -> String? {
        if editsAccountKey(id) { return maskedKey(id) }
        guard let provider = DeviceMetadataLookup.Provider(rawValue: id) else { return nil }
        return DeviceMetadataCredentials.maskedKey(for: provider)
    }

    private var servicesSection: some View {
        Section {
            ForEach(services) { service in
                let configured = serviceConfigured(service.id)
                let statusText: String = {
                    if editsAccountKey(service.id) && resolvedConfig == nil && !isPreviewSeeded {
                        return bookDockText("读取中…")
                    }
                    return bookDockText(configured ? "已配置" : "未配置")
                }()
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
                        .overlay(
                            RoundedRectangle(cornerRadius: 7, style: .continuous)
                                .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
                        )

                        Text(service.title)
                            .foregroundStyle(.primary)
                        Spacer()
                        Text(statusText)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                        Image(systemName: "chevron.right")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.tertiary)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .contextMenu {
                    if model.server?.account != nil, !editsAccountKey(service.id) {
                        Button(isConfigured(service.id) ? bookDockText("使用账号密钥") : bookDockText("上传到服务器")) {
                            transferring = service
                        }
                    }
                }
            }
        } header: {
            Text(bookDockText("API 密钥"))
        } footer: {
            if !usesServer {
                Text(bookDockText("密钥仅保存在本机钥匙串。"))
            }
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
                            .background(Color(.systemBackground))
                            .clipShape(RoundedRectangle(cornerRadius: 7, style: .continuous))
                            .overlay(
                                RoundedRectangle(cornerRadius: 7, style: .continuous)
                                    .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
                            )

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
                        if source.variables?.isEmpty == false {
                            Button { editingVariables = source } label: { Label(bookDockText("配置"), systemImage: "slider.horizontal.3") }
                        }
                        if isDeviceSource(source.id), let account = model.server?.account {
                            if accountSources.contains(where: { $0.id == source.id && $0.originRef?.hasPrefix("device-transfer:") != true }) {
                                Button(bookDockText("使用账号刮削源")) {
                                    MetadataSourceOwner.preferAccount(provider: "personal:" + source.id, account: account)
                                    localServicesRevision += 1
                                }
                            } else {
                                Button { publishingSource = source } label: { Label(bookDockText("上传到服务器"), systemImage: "icloud.and.arrow.up") }
                            }
                        } else if let account = model.server?.account, deviceSources.contains(where: { $0.id == source.id }) {
                            Button(bookDockText("使用本机刮削源")) {
                                MetadataSourceOwner.preferDeviceSource(source.id, account: account)
                                localServicesRevision += 1
                            }
                        }
                        Button(role: .destructive) {
                            deletingSource = source
                        } label: {
                            Label(bookDockText("移除"), systemImage: "trash")
                        }
                    }
                }
            }
            if let sourcesLoadError, resolvedSources.isEmpty && deviceSources.isEmpty {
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

    private func loadData(force: Bool = false, userInitiated: Bool = false) async {
        guard let server = model.server, !loading else { return }
        loading = true
        defer { loading = false }

        async let cfg = server.cachedMetadataConfiguration(force: force)
        async let list = server.cachedMetadataSources(force: force)
        var reportedError = false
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
            if userInitiated, !(resolvedSources.isEmpty && deviceSources.isEmpty) {
                model.showError(error)
                reportedError = true
            }
        }
        do {
            let configuration = try await cfg
            if model.server === server, !Task.isCancelled { config = configuration }
        } catch is CancellationError {
            return
        } catch {
            guard model.server === server, !Task.isCancelled else { return }
            if (error as? ServerError)?.deniesAccess == true { config = nil }
            if userInitiated, !reportedError {
                model.showError(error)
            }
        }
    }

    private func installFromGitHub() async {
        let trimmed = githubURLText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let url = URL(string: trimmed) else {
            errorMessage = bookDockText("请输入有效的 GitHub 地址。")
            return
        }
        installingSource = true
        defer { installingSource = false }
        do {
            guard let server = model.server, server.account != nil else {
                _ = try await DevicePersonalMetadataPackage.install(github: url)
                deviceSources = DevicePersonalMetadataPackage.list()
                return
            }
            let installed = try await server.installMetadataSource(githubURL: url)
            guard model.server === server else { return }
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
            guard let server = model.server, server.account != nil else {
                _ = try await DevicePersonalMetadataPackage.install(fileURL)
                deviceSources = DevicePersonalMetadataPackage.list()
                return
            }
            let installed = try await server.installMetadataSource(zip: fileURL)
            guard model.server === server else { return }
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
        do {
            if isDeviceSource(source.id) {
                try DevicePersonalMetadataPackage.remove(source.id)
                deviceSources = DevicePersonalMetadataPackage.list()
                return
            }
            guard let server = model.server, let account = server.account else { throw DeviceMetadataError.unavailable }
            try await server.removeMetadataSource(source.sourceId)
            MetadataSecrets.clear(scope: MetadataSecrets.accountScope(account), id: "personal:" + source.id)
            MetadataSourceOwner.preferDeviceSource(source.id, account: account)
            guard model.server === server, server.account == account else { return }
            personalSources.removeAll { $0.sourceId == source.sourceId }
            sourceIcons.removeValue(forKey: source.sourceId)
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }
    private func transferKey(_ service: ServiceDescriptor) async {
        guard let server = model.server, let account = server.account,
              let provider = DeviceMetadataLookup.Provider(rawValue: service.id),
              let key = DeviceMetadataCredentials.key(for: provider) else { return }
        do {
            let current = try await server.cachedMetadataConfiguration(force: true)
            guard model.server === server, server.account == account else { return }
            let alreadyConfigured = service.id == "weread" ? current.weread : current.googlebooks
            if !alreadyConfigured {
                config = try await server.updateMetadataConfiguration(provider: service.id, key: key)
            } else {
                config = current
            }
            guard model.server === server, server.account == account,
                  DeviceMetadataCredentials.key(for: provider) == key else { return }
            if alreadyConfigured {
                MetadataSourceOwner.preferAccount(provider: service.id, account: account)
            } else {
                try DeviceMetadataCredentials.setKey(nil, for: provider)
            }
            localServicesRevision += 1
        } catch { errorMessage = BookDockServer.userFacingMessage(for: error) }
    }

    private func transferSource(_ source: PersonalMetadataSource) async {
        guard let server = model.server, let account = server.account else { return }
        do {
            let package = try DevicePersonalMetadataPackage.load(source.id)
            let values = package.overrides
            let id = try package.transferID(account: account)
            let receipt = try await server.transferMetadataSource(zip: package.archive, id: id, values: values)
            guard model.server === server, server.account == account,
                  receipt.id == source.id, receipt.originRef == "device-transfer:" + id.uuidString,
                  try DevicePersonalMetadataPackage.load(source.id).generation == package.generation,
                  package.overrides == values else { return }
            try DevicePersonalMetadataPackage.remove(source.id)
            package.clearTransfer(account: account)
            deviceSources = DevicePersonalMetadataPackage.list()
            await loadData(force: true)
        } catch { errorMessage = BookDockServer.userFacingMessage(for: error) }
    }

}

private struct ServiceAPIKeySheet: View {
    @Bindable var model: AppModel
    let service: ThirdPartyServicesSettingsView.ServiceDescriptor
    let usesServer: Bool
    let targetAccount: ServerAccount?
    let isConfigured: Bool
    let maskedKey: String?
    let onUpdated: (MetadataLookupConfiguration?) -> Void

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
                        if !usesServer {
                            Text(bookDockText("密钥仅保存在本机钥匙串。"))
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        }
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
            let ok: Bool
            if usesServer {
                guard let server = model.server, let targetAccount, server.account == targetAccount else { throw CancellationError() }
                ok = try await server.testMetadataConnection(provider: service.id, key: trimmed.isEmpty ? nil : trimmed)
            } else if let provider = DeviceMetadataLookup.Provider(rawValue: service.id) {
                ok = try await DeviceMetadataLookup.shared.testConnection(
                    provider: provider,
                    key: trimmed.isEmpty ? nil : trimmed
                )
            } else {
                ok = false
            }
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
            if usesServer {
                guard let server = model.server, let targetAccount, server.account == targetAccount else { throw CancellationError() }
                let updated = try await server.updateMetadataConfiguration(provider: service.id, key: key)
                MetadataSecrets.clear(scope: MetadataSecrets.accountScope(targetAccount), id: service.id)
                guard model.server === server, server.account == targetAccount else { throw CancellationError() }
                onUpdated(updated)
            } else if let provider = DeviceMetadataLookup.Provider(rawValue: service.id) {
                try DeviceMetadataCredentials.setKey(key, for: provider)
                onUpdated(nil)
            }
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

#Preview("三方服务 – 未连接") {
    NavigationStack {
        ThirdPartyServicesSettingsView(model: .preview())
    }
}
#endif
