import SwiftUI

struct ReaderTransitionNamespaceKey: EnvironmentKey {
    static let defaultValue: Namespace.ID? = nil
}

extension EnvironmentValues {
    var readerTransitionNamespace: Namespace.ID? {
        get { self[ReaderTransitionNamespaceKey.self] }
        set { self[ReaderTransitionNamespaceKey.self] = newValue }
    }
}

extension View {
    @ViewBuilder
    func readerTransitionSource(id: String, in namespace: Namespace.ID?) -> some View {
        if #available(iOS 18.0, *), let namespace {
            self.matchedTransitionSource(id: id, in: namespace)
        } else {
            self
        }
    }

    @ViewBuilder
    func readerZoomTransition(sourceID: String?, in namespace: Namespace.ID) -> some View {
        if #available(iOS 18.0, *), let sourceID {
            self.navigationTransition(.zoom(sourceID: sourceID, in: namespace))
        } else {
            self
        }
    }
}

struct RootTabView: View {
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.colorScheme) private var systemColorScheme
    @Namespace private var readerTransitionNamespace
    @State private var model: AppModel
    @State private var showConnectSheet = false
    @State private var showOpeningIndicator = false
    @State private var preparingDeviceLibrary = true
    private let isPreview: Bool

    init(model: AppModel? = nil, isPreview: Bool = false) {
        _model = State(initialValue: model ?? AppModel())
        self.isPreview = isPreview
    }

    private var effectiveColorScheme: ColorScheme {
        model.appPreferences.appearance.colorScheme ?? systemColorScheme
    }

    var body: some View {
        Group {
            if preparingDeviceLibrary && !isPreview {
                ProgressView()
            } else {
                tabContent
            }
        }
            .environment(\.locale, model.appPreferences.language.locale)
            .environment(\.colorScheme, effectiveColorScheme)
            .overlay(alignment: .top) {
                if let toast = model.toast {
                    ToastBanner(message: toast)
                        .padding(.top, 8)
                        .allowsHitTesting(false)
                        .transition(.move(edge: .top).combined(with: .opacity))
                }
            }
            .sensoryFeedback(trigger: model.toast?.id) { _, _ in
                switch model.toast?.style {
                case .success: return .success
                case .warning: return .warning
                case .error: return .error
                case .info, .none: return nil
                }
            }
            .onAppear {
                guard !isPreview else { return }
                try? model.reloadIncomingBooks()
            }
            .task {
                guard !isPreview, preparingDeviceLibrary else { return }
                do {
                    try await Task.detached(priority: .userInitiated) { try DeviceVaultDatabase.shared.prepare() }.value
                    model.reloadDeviceBooks()
                } catch {
                    model.deviceLibraryLoadError = BookDockServer.userFacingMessage(for: error)
                }
                preparingDeviceLibrary = false
            }
            .onOpenURL { url in Task { await model.receiveExternalBook(url) } }
            .task {
                guard !isPreview else { return }
                ReaderWebViewWarmup.prewarm()
                await model.restoreServer()
            }
            .task(id: model.deviceTimerExpiry) {
                guard !isPreview, let expiry = model.deviceTimerExpiry else { return }
                do { try await Task.sleep(for: .milliseconds(max(0, expiry - AutomaticReadingTimer.now))) } catch { return }
                await model.refreshArchive()
            }
            .task(id: model.server?.account.map { ReadingContent.hash([$0.instance.absoluteString, $0.id]) }) {
                guard model.server != nil else { return }
                if scenePhase == .active, let server = model.server {
                    ReadingOrderSync.shared.resume(on: server, immediately: true)
                }
                await model.refreshUnreadNotifications()
                while !Task.isCancelled {
                    if scenePhase == .active {
                        await model.flushPendingSync()
                    }
                    try? await Task.sleep(for: .seconds(8))
                }
            }
            .onChange(of: scenePhase) { _, phase in
                if phase == .active {
                    try? model.reloadIncomingBooks()
                    Task {
                        await model.flushPendingSync(retryOrdersNow: true)
                        await model.refreshUnreadNotifications()
                    }
                }
            }
            .sheet(isPresented: $showConnectSheet) {
                ServerConnectSheet(model: model)
            }
            .environment(\.readerTransitionNamespace, readerTransitionNamespace)
            .fullScreenCover(isPresented: Binding(
                get: { model.publication != nil || model.openingBook != nil },
                set: { if !$0 { model.dismissReader() } }
            ), onDismiss: {
                model.closeReader()
                model.readerTransitionSourceID = nil
            }) {
                Group {
                    if let book = model.publication {
                        ReadingScreen(publication: book, server: model.server, remoteStore: model.remoteStore,
                                      shareAuthor: model.shareAuthorIdentity, systemColorScheme: effectiveColorScheme,
                                      automaticTimingEnabled: model.appPreferences.automaticReadingTimer,
                                      initiallyShowingLoadingIndicator: showOpeningIndicator,
                                      onAutomaticTimingChanged: { enabled in
                                          model.appPreferences.automaticReadingTimer = enabled
                                      }) {
                            model.dismissReader()
                        }
                        .id(book.id)
                    } else if let book = model.openingBook, let server = model.server, let account = server.account {
                        let bookKey = ReadingContent.serverBookKey(instance: account.instance, accountID: account.id, bookVersionID: book.id)
                        let theme = (server.cachedReaderTheme(account: account) ?? ReaderTheme()).withDeviceAppearance(bookKey: bookKey)
                        ZStack {
                            theme.openingBackground(systemDark: effectiveColorScheme == .dark).ignoresSafeArea()
                            if showOpeningIndicator {
                                ReaderOpeningOverlay(title: book.title, status: bookDockText("正在打开…")) {
                                    model.dismissReader()
                                }
                                .transition(.opacity)
                            }
                        }
                        .task(id: book.id) {
                            showOpeningIndicator = false
                            try? await Task.sleep(nanoseconds: 650_000_000)
                            if !Task.isCancelled && model.publication == nil && model.openingBook?.id == book.id {
                                withAnimation(.easeIn(duration: 0.15)) {
                                    showOpeningIndicator = true
                                }
                            }
                        }
                    }
                }
                .readerZoomTransition(sourceID: model.readerTransitionSourceID, in: readerTransitionNamespace)
            }
            .alert(
                bookDockText("已有对应的 TXT"),
                isPresented: Binding(
                    get: { model.correspondingUpload != nil },
                    set: { if !$0 { model.correspondingUpload = nil } }
                ),
                presenting: model.correspondingUpload
            ) { upload in
                Button(bookDockText("仍然上传")) {
                    model.confirmCorrespondingUpload(upload)
                }
                Button(bookDockText("取消"), role: .cancel) {}
            } message: { upload in
                Text(upload.title)
            }
            .alert(
                bookDockText("导入书籍"),
                isPresented: Binding(
                    get: { model.pendingImport != nil },
                    set: { _ in }
                ),
                presenting: model.pendingImport
            ) { incoming in
                ForEach(model.availableImportDestinations, id: \.self) { destination in
                    Button(destination == .server ? bookDockText("上传到服务器") : bookDockText("导入到本机")) {
                        model.importIncomingBook(incoming, to: destination)
                    }
                }
                Button(bookDockText("取消"), role: .cancel) {
                    try? model.discardIncomingBook(incoming)
                }
            } message: { incoming in
                Text(incoming.file.lastPathComponent)
            }
            .alert(
                bookDockText("书坞"),
                isPresented: Binding(
                    get: { model.alertMessage != nil },
                    set: { if !$0 { model.alertMessage = nil } }
                )
            ) {
                Button(bookDockText("好"), role: .cancel) { model.alertMessage = nil }
            } message: {
                Text(model.alertMessage ?? "")
            }
    }

    private var tabContent: some View {
        TabView {
            LibraryView(model: model)
                .tabItem {
                    Label(bookDockText("书库"), systemImage: "books.vertical")
                }

            ArchiveView(model: model, isPreview: isPreview)
                .tabItem {
                    Label(bookDockText("档案"), systemImage: "book.pages")
                }

            SettingsView(model: model, showConnectSheet: $showConnectSheet)
                .tint(nil as Color?)
                .tabItem {
                    Label(bookDockText("设置"), systemImage: "gearshape")
                }
                .badge(model.unreadNotificationCount)
        }
        .tint(.primary)
    }
}

#if DEBUG
#Preview("主界面（含底部 Tab）") {
    RootTabView(model: .preview(), isPreview: true)
}
#endif
