import SwiftUI
import UIKit

struct SettingsView: View {
    @Bindable var model: AppModel
    @Binding var showConnectSheet: Bool
    @State private var confirmingLogout = false
    @State private var cachedStorageBytes: Int64?

    var body: some View {
        NavigationStack {
            List {
                accountSection
                appearanceAndLanguageSection
                librarySection
                readingSection
                aboutSection
                developerSection
                logoutSection
            }
            .listStyle(.insetGrouped)
            .navigationTitle(bookDockText("设置"))
            .navigationBarTitleDisplayMode(.large)
            .toolbar {
                if model.server != nil {
                    ToolbarItem(placement: .topBarTrailing) {
                        NavigationLink {
                            NotificationsView(model: model)
                                .id(model.server.map(ObjectIdentifier.init))
                        } label: {
                            notificationBellLabel
                        }
                        .accessibilityLabel(notificationAccessibilityLabel)
                    }
                }
            }
            .task(id: "\(model.deviceBooks.count)-\(model.downloadedBooks.count)") {
                let downloadedBytes = model.cachedServerBooks.reduce(Int64(0)) { $0 + $1.bytes }
                let deviceBytes = await Task.detached(priority: .utility) {
                    (try? DeviceLibrary.storageBytes(in: DeviceBook.library)) ?? 0
                }.value
                cachedStorageBytes = deviceBytes + downloadedBytes
            }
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
            .confirmationDialog(
                bookDockText("退出登录？"),
                isPresented: $confirmingLogout,
                titleVisibility: .visible
            ) {
                Button(bookDockText("退出登录"), role: .destructive) {
                    Task { await model.logout() }
                }
                Button(bookDockText("取消"), role: .cancel) {}
            } message: {
                Text(bookDockText("退出后本机书籍与偏好设置仍会保留。"))
            }
        }
    }

    private var notificationBellLabel: some View {
        ZStack(alignment: .topTrailing) {
            Image(systemName: "bell")
                .foregroundStyle(.primary)
            if model.unreadNotificationCount > 0 {
                Circle()
                    .fill(Color.red)
                    .frame(width: 8, height: 8)
                    .offset(x: 2, y: -1)
            }
        }
    }

    private var notificationAccessibilityLabel: String {
        if model.unreadNotificationCount > 0 {
            return String(format: bookDockText("通知，%lld 条未读"), Int64(model.unreadNotificationCount))
        }
        return bookDockText("通知")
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
                        Text(model.effectiveBio.isEmpty ? bookDockText("查看个人主页") : model.effectiveBio)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
                .padding(.vertical, 6)
            }

            if model.server == nil {
                Button {
                    showConnectSheet = true
                } label: {
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(bookDockText("连接服务器"))
                                .foregroundStyle(.primary)
                            Text(bookDockText("同步书库、进度与笔记"))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        Spacer()
                        Image(systemName: "chevron.right")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.tertiary)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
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

            NavigationLink {
                OfflineDownloadsView(model: model)
            } label: {
                LabeledContent(
                    bookDockText("存储管理"),
                    value: cachedStorageBytes.map(formatBytes) ?? ""
                )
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
                TTSSettingsView(server: model.server)
                    .id(model.server.map(ObjectIdentifier.init))
            } label: {
                Text(bookDockText("朗读"))
            }

            NavigationLink {
                AISettingsView(server: model.server)
                    .id(model.server.map(ObjectIdentifier.init))
            } label: {
                Text(bookDockText("AI 助手"))
            }

            NavigationLink {
                DictionariesSettingsView(server: model.server)
                    .id(model.server.map(ObjectIdentifier.init))
            } label: {
                Text(bookDockText("词典"))
            }

            NavigationLink {
                ReplacementsSettingsView(model: model)
            } label: {
                Text(bookDockText("文本替换"))
            }

            NavigationLink {
                TocRulesSettingsView(model: model)
            } label: {
                Text(bookDockText("目录规则"))
            }
        }
    }

    private var aboutSection: some View {
        let version = model.buildInformation.version
        return Section {
            NavigationLink {
                AboutSettingsView(model: model)
            } label: {
                LabeledContent(
                    bookDockText("关于书坞"),
                    value: version.isEmpty ? "" : (version.hasPrefix("v") ? version : "v\(version)")
                )
            }
        }
    }

    @ViewBuilder
    private var developerSection: some View {
        #if DEBUG
        if let sample = Bundle.main.url(forResource: "epub-sample", withExtension: "epub"),
           let sampleID = UUID(uuidString: "BA593111-7A17-4025-8C35-6F8D4E1F6BE9") {
            Section(bookDockText("开发者")) {
                Button(bookDockText("打开引擎样书")) {
                    model.publication = ReadingPublication(
                        title: "EPUB 样书",
                        input: sample,
                        content: .device(bookID: sampleID, revisionID: "sample")
                    )
                }
                .foregroundStyle(.primary)
            }
        }
        #endif
    }

    private func formatBytes(_ bytes: Int64) -> String {
        ByteCountFormatter.string(fromByteCount: bytes, countStyle: .file)
    }
}

#if DEBUG
#Preview("设置") {
    SettingsView(model: .preview(), showConnectSheet: .constant(false))
}
#endif
