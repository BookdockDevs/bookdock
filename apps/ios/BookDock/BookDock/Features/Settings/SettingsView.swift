import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct SettingsView: View {
    @Bindable var model: AppModel
    @Binding var showConnectSheet: Bool
    @State private var confirmingLogout = false
    @State private var syncing = false
    @State private var cachedStorageUsage: (deviceBytes: Int64, downloadedBytes: Int64, downloads: [ServerBook])?

    private var syncStatus: RemoteReadingStore.SyncStatus? {
        try? model.readingSyncStatus()
    }

    private var currentStorageUsage: (deviceBytes: Int64, downloadedBytes: Int64, downloads: [ServerBook]) {
        cachedStorageUsage ?? (0, 0, model.downloadedBooks)
    }

    var body: some View {
        NavigationStack {
            List {
                accountSection
                appearanceAndLanguageSection
                librarySection
                readingSection
                storageSection
                aboutSection
                developerSection
                logoutSection
            }
            .listStyle(.insetGrouped)
            .navigationTitle(bookDockText("设置"))
            .task(id: "\(model.deviceBooks.count)-\(model.downloadedBooks.count)") {
                let downloads = model.cachedServerBooks
                let downloadedBytes = downloads.reduce(0) { $0 + $1.bytes }
                let downloadedBooks = downloads.map(\.book)
                let deviceBytes = await Task.detached(priority: .utility) {
                    (try? DeviceLibrary.storageBytes(in: DeviceBook.library)) ?? 0
                }.value
                cachedStorageUsage = (deviceBytes, downloadedBytes, downloadedBooks)
            }
            .navigationBarTitleDisplayMode(.large)
            .task {
                try? await model.refreshSettingsData()
            }
            .task(id: model.server.map(ObjectIdentifier.init), priority: .utility) {
                if let server = model.server, let account = server.account {
                    _ = try? await server.aiConfiguration()
                    if let services = try? await server.speechServices() {
                        await DeviceTTSStore.shared.syncPersonalServices(services: services, account: account, server: server)
                    }
                }
            }
            .alert(bookDockText("退出当前实例？"), isPresented: $confirmingLogout) {
                Button(bookDockText("退出登录"), role: .destructive) {
                    Task { await model.logout() }
                }
                Button(bookDockText("取消"), role: .cancel) {}
            }
        }
    }

    @ViewBuilder
    private var accountSection: some View {
        Section {
            NavigationLink {
                ProfileView(model: model, userID: nil)
            } label: {
                HStack(spacing: 14) {
                    UserAvatarView(
                        avatarKey: model.effectiveAvatarKey,
                        name: model.effectiveDisplayName,
                        server: model.server,
                        size: 56,
                        overrideImage: model.effectiveAvatarOverride
                    )
                    VStack(alignment: .leading, spacing: 3) {
                        Text(model.effectiveDisplayName)
                            .font(.title3.weight(.semibold))
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                        if let server = model.server {
                            Text(server.baseURL.host ?? server.baseURL.absoluteString)
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                        if !model.effectiveBio.isEmpty {
                            Text(model.effectiveBio)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        } else if model.server == nil {
                            Text(bookDockText("查看个人主页"))
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                    }
                }
                .padding(.vertical, 6)
            }

            if model.server != nil {
                NavigationLink {
                    NotificationsView(model: model)
                        .id(model.server.map(ObjectIdentifier.init))
                } label: {
                    HStack {
                        Label(bookDockText("消息通知"), systemImage: "bell")
                        Spacer()
                        if model.unreadNotificationCount > 0 {
                            Text("\(model.unreadNotificationCount)")
                                .font(.caption2.weight(.semibold).monospacedDigit())
                                .foregroundStyle(.white)
                                .padding(.horizontal, 7)
                                .padding(.vertical, 2)
                                .background(Color.red, in: Capsule())
                        }
                    }
                }

                if let status = syncStatus, status.rejected > 0 {
                    Button {
                        Task { await runSynchronize() }
                    } label: {
                        HStack {
                            Label {
                                Text(bookDockText("有 \(status.rejected) 条记录需要处理"))
                                    .foregroundStyle(.orange)
                            } icon: {
                                Image(systemName: "exclamationmark.triangle")
                                    .foregroundStyle(.orange)
                            }
                            Spacer()
                            if syncing {
                                ProgressView()
                            } else {
                                Text(bookDockText("重试"))
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                    .disabled(syncing)
                }
            } else {
                Button {
                    showConnectSheet = true
                } label: {
                    HStack(spacing: 12) {
                        Label {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(bookDockText("连接服务器"))
                                    .foregroundStyle(.primary)
                                Text(bookDockText("同步书库、进度与笔记"))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        } icon: {
                            Image(systemName: "icloud")
                                .foregroundStyle(.secondary)
                        }
                        Spacer()
                        Image(systemName: "chevron.right")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.tertiary)
                    }
                }
            }
        }
    }

    @ViewBuilder
    private var logoutSection: some View {
        if model.server != nil {
            Section {
                Button(bookDockText("退出登录"), role: .destructive) {
                    confirmingLogout = true
                }
                .frame(maxWidth: .infinity, alignment: .center)
            }
        }
    }

    private var appearanceAndLanguageSection: some View {
        Section(bookDockText("通用")) {
            Picker(bookDockText("外观"), selection: $model.appPreferences.appearance) {
                Text(bookDockText("跟随系统")).tag(AppPreferences.Appearance.automatic)
                Text(bookDockText("浅色")).tag(AppPreferences.Appearance.light)
                Text(bookDockText("深色")).tag(AppPreferences.Appearance.dark)
            }

            Picker(bookDockText("语言"), selection: $model.appPreferences.language) {
                Text(bookDockText("跟随系统")).tag(AppPreferences.Language.automatic)
                Text("简体中文").tag(AppPreferences.Language.chinese)
                Text("English").tag(AppPreferences.Language.english)
            }
        }
    }

    private var librarySection: some View {
        Section(bookDockText("书库")) {
            Picker(bookDockText("封面显示"), selection: $model.appPreferences.coverDisplayMode) {
                ForEach(CoverDisplayMode.allCases) { mode in
                    Text(mode.label).tag(mode)
                }
            }

            if model.allowsServerUpload {
                Picker(bookDockText("默认添加位置"), selection: $model.appPreferences.defaultImportDestination) {
                    Text(bookDockText("本机")).tag(BookImportDestination.device)
                    Text(bookDockText("云端")).tag(BookImportDestination.server)
                }
            } else {
                LabeledContent(bookDockText("默认添加位置"), value: bookDockText("本机"))
            }

            Toggle(
                bookDockText("自动整理书名"),
                isOn: Binding(
                    get: { model.normalizeTitle },
                    set: { enabled in
                        Task {
                            do {
                                try await model.setNormalizeTitle(enabled)
                            } catch {
                                model.showError(error)
                            }
                        }
                    }
                )
            )

            Picker(
                bookDockText("回收站自动清理"),
                selection: Binding(
                    get: { model.trashAutoCleanDays },
                    set: { days in
                        Task {
                            do {
                                try await model.setTrashAutoCleanDays(days)
                            } catch {
                                model.showError(error)
                            }
                        }
                    }
                )
            ) {
                Text(bookDockText("永不清理")).tag(0)
                Text(bookDockText("7 天")).tag(7)
                Text(bookDockText("30 天")).tag(30)
            }

            if model.isConnected && model.server != nil {
                NavigationLink {
                    ThirdPartyServicesSettingsView(model: model)
                        .id(model.server.map(ObjectIdentifier.init))
                } label: {
                    Text(bookDockText("三方服务"))
                }
            }
        }
    }

    private var readingSection: some View {
        Section(bookDockText("阅读")) {
            Toggle(bookDockText("自动阅读计时"), isOn: $model.appPreferences.automaticReadingTimer)

            NavigationLink {
                SelectionToolbarSettingsView()
            } label: {
                Text(bookDockText("选中文本工具"))
            }

            NavigationLink {
                TocRulesSettingsView(model: model)
            } label: {
                Text(bookDockText("TXT 目录规则"))
            }

            NavigationLink {
                ReplacementsSettingsView(model: model)
            } label: {
                Text(bookDockText("文本替换"))
            }

            NavigationLink {
                DictionariesSettingsView(server: model.server)
                    .id(model.server.map(ObjectIdentifier.init))
            } label: {
                Text(bookDockText("词典"))
            }

            NavigationLink {
                TTSSettingsView(server: model.server)
                    .id(model.server.map(ObjectIdentifier.init))
            } label: {
                Text(bookDockText("朗读服务"))
            }

            NavigationLink {
                AISettingsView(server: model.server)
                    .id(model.server.map(ObjectIdentifier.init))
            } label: {
                Text(bookDockText("AI 助手"))
            }
        }
    }

    private var storageSection: some View {
        let usage = currentStorageUsage
        let totalCount = model.deviceBooks.count + usage.downloads.count
        let totalBytes = usage.deviceBytes + usage.downloadedBytes
        return Section(bookDockText("存储与离线")) {
            NavigationLink {
                OfflineDownloadsView(model: model)
            } label: {
                LabeledContent(
                    bookDockText("存储管理"),
                    value: "\(totalCount) · \(formatBytes(totalBytes))"
                )
            }
        }
    }

    private var aboutSection: some View {
        let info = model.buildInformation
        return Section(bookDockText("关于")) {
            if !info.version.isEmpty {
                let versionText = info.build.isEmpty ? info.version : "\(info.version) (\(info.build))"
                LabeledContent(bookDockText("版本"), value: versionText)
            }

            if let instanceVersion = info.instanceVersion, !instanceVersion.isEmpty {
                LabeledContent(bookDockText("服务器版本"), value: instanceVersion)
            }

            Button(bookDockText("复制诊断信息")) {
                UIPasteboard.general.string = info.diagnostics
                model.showToast(.success, bookDockText("已复制诊断信息"))
            }

            if let feedbackURL = info.feedbackURL {
                Link(bookDockText("问题反馈"), destination: feedbackURL)
            }

            if !info.licenses.isEmpty {
                NavigationLink {
                    LicensesView(licenses: info.licenses)
                } label: {
                    Text(bookDockText("开源许可"))
                }
            }
        }
    }

    @ViewBuilder
    private var developerSection: some View {
        #if DEBUG
        if let sample = Bundle.main.url(forResource: "epub-sample", withExtension: "epub"),
           let sampleID = UUID(uuidString: "BA593111-7A17-4025-8C35-6F8D4E1F6BE9") {
            Section(bookDockText("开发者")) {
                Button {
                    model.publication = ReadingPublication(
                        title: "EPUB 样书",
                        input: sample,
                        content: .device(bookID: sampleID, revisionID: "sample")
                    )
                } label: {
                    Label(bookDockText("打开引擎样书"), systemImage: "book.closed")
                }
            }
        }
        #endif
    }

    private func runSynchronize() async {
        syncing = true
        defer { syncing = false }
        do {
            let status = try await model.synchronize()
            if status.rejected > 0 {
                model.showToast(.warning, bookDockText("有记录需要处理"))
            } else if status.pending > 0 {
                model.showToast(.info, bookDockText("仍有记录待同步"))
            } else {
                model.showToast(.success, bookDockText("同步完成"))
            }
        } catch where BookDockServer.isTransportFailure(error) {
            model.showToast(.warning, bookDockText("网络不可用，待同步记录已保留"))
        } catch {
            model.showError(error)
        }
    }

    private func formatBytes(_ bytes: Int64) -> String {
        ByteCountFormatter.string(fromByteCount: bytes, countStyle: .file)
    }
}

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
            servicesSection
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
        .task {
            if !isPreviewSeeded {
                await loadData()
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
        .alert(
            bookDockText("移除刮削源「\(deletingSource?.name ?? "")」？"),
            isPresented: Binding(get: { deletingSource != nil }, set: { if !$0 { deletingSource = nil } }),
            presenting: deletingSource
        ) { source in
            Button(bookDockText("移除"), role: .destructive) {
                Task { await removeSource(source) }
            }
            Button(bookDockText("取消"), role: .cancel) {}
        } message: { _ in
            Text(bookDockText("移除后将无法继续使用该个人刮削源。"))
        }
        .alert(bookDockText("书坞"), isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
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

    private var sourcesSection: some View {
        Section {
            if !hasResolvedSources && sourcesLoadError == nil {
                HStack {
                    Spacer()
                    ProgressView()
                    Spacer()
                }
            } else if hasResolvedSources && resolvedSources.isEmpty && sourcesLoadError == nil {
                Text(bookDockText("暂无已安装的个人刮削源"))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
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
                    .tint(.blue)
                    .disabled(saving || testing || apiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
            .alert(bookDockText("书坞"), isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
                Button(bookDockText("好"), role: .cancel) {}
            } message: {
                Text(errorMessage ?? "")
            }
        }
        .tint(.primary)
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

#if DEBUG
#Preview("设置") {
    SettingsView(model: .preview(), showConnectSheet: .constant(false))
}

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
#endif
