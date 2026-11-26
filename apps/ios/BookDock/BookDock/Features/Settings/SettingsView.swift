import SwiftUI
import UIKit

struct SettingsView: View {
    @Bindable var model: AppModel
    @Binding var showConnectSheet: Bool
    @State private var confirmingLogout = false
    @State private var syncing = false

    private var syncStatus: RemoteReadingStore.SyncStatus? {
        try? model.readingSyncStatus()
    }

    private var currentStorageUsage: (deviceBytes: Int64, downloadedBytes: Int64, downloads: [ServerBook]) {
        (try? model.storageUsage()) ?? (0, 0, model.downloadedBooks)
    }

    var body: some View {
        NavigationStack {
            List {
                accountSection
                appearanceAndLanguageSection
                librarySection
                storageSection
                aboutSection
                developerSection
            }
            .listStyle(.insetGrouped)
            .navigationTitle(bookDockText("设置"))
            .task {
                try? await model.refreshSettingsData()
            }
            .confirmationDialog(bookDockText("确定退出当前实例吗？"), isPresented: $confirmingLogout, titleVisibility: .visible) {
                Button(bookDockText("退出登录"), role: .destructive) {
                    Task { await model.logout() }
                }
                Button(bookDockText("取消"), role: .cancel) {}
            }
        }
    }

    @ViewBuilder
    private var accountSection: some View {
        Section(bookDockText("账号")) {
            if let server = model.server {
                LabeledContent(bookDockText("服务器"), value: server.baseURL.host ?? server.baseURL.absoluteString)

                if let username = model.activeAccount?.username, !username.isEmpty {
                    LabeledContent(bookDockText("用户名"), value: username)
                } else if let account = server.account {
                    LabeledContent(bookDockText("账号 ID"), value: account.id)
                }

                if let status = syncStatus {
                    LabeledContent(bookDockText("同步状态")) {
                        if status.rejected > 0 {
                            Text(bookDockText("有 \(status.rejected) 条记录需要处理"))
                                .foregroundStyle(.orange)
                        } else if status.pending > 0 {
                            Text(bookDockText("有 \(status.pending) 条记录待同步"))
                                .foregroundStyle(.secondary)
                        } else {
                            Text(bookDockText("已同步"))
                                .foregroundStyle(.secondary)
                        }
                    }
                }

                Button {
                    Task { await runSynchronize() }
                } label: {
                    HStack {
                        Text(bookDockText("立即同步"))
                        Spacer()
                        if syncing {
                            ProgressView()
                        }
                    }
                }
                .disabled(syncing)

                Button(bookDockText("退出登录"), role: .destructive) {
                    confirmingLogout = true
                }
            } else {
                Button {
                    showConnectSheet = true
                } label: {
                    Label(bookDockText("登录"), systemImage: "person.crop.circle")
                }
            }
        }
    }

    private var appearanceAndLanguageSection: some View {
        Section(bookDockText("外观与语言")) {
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
        Section(bookDockText("书库与导入")) {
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
                                model.alertMessage = error.localizedDescription
                            }
                        }
                    }
                )
            )

            NavigationLink {
                DirectorySortSettingsView(model: model)
            } label: {
                Text(bookDockText("目录排序"))
            }
        }
    }

    private var storageSection: some View {
        let usage = currentStorageUsage
        return Section(bookDockText("存储与离线")) {
            LabeledContent(
                bookDockText("本机导入书籍"),
                value: "\(model.deviceBooks.count) · \(formatBytes(usage.deviceBytes))"
            )

            NavigationLink {
                OfflineDownloadsView(model: model)
            } label: {
                LabeledContent(
                    bookDockText("已下载离线书籍"),
                    value: "\(usage.downloads.count) · \(formatBytes(usage.downloadedBytes))"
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
            model.alertMessage = error.localizedDescription
        }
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
