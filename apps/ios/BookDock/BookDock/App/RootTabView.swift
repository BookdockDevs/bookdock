import Network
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

private struct TabReselectionKey: EnvironmentKey {
    static let defaultValue = 0
}

extension EnvironmentValues {
    var tabReselection: Int {
        get { self[TabReselectionKey.self] }
        set { self[TabReselectionKey.self] = newValue }
    }
}

enum RootScrollAnchor: Hashable {
    case top
}

struct RootScrollModifier: ViewModifier {
    @Environment(\.tabReselection) private var reselection
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var returningToTop = false
    var atTop: Bool = false
    var refresh: (() -> Void)? = nil

    func body(content: Content) -> some View {
        ScrollViewReader { proxy in
            content.onChange(of: reselection) {
                guard !returningToTop else { return }
                if atTop, let refresh {
                    refresh()
                    return
                }
                returningToTop = true
                withAnimation(reduceMotion ? nil : .easeOut(duration: 0.3), completionCriteria: .removed) {
                    proxy.scrollTo(RootScrollAnchor.top, anchor: .top)
                } completion: {
                    returningToTop = false
                }
            }
        }
    }
}

struct RootTabView: View {
    private enum Tab: Hashable {
        case library, archive, settings
    }

    private struct ReadingTabRefresh: Equatable {
        let tab: Tab
        let connectionGeneration: Int
        let archiveAccount: ServerAccount?
    }

    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.colorScheme) private var systemColorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Namespace private var readerTransitionNamespace
    @State private var model: AppModel
    @State private var showConnectSheet = false
    @State private var readerChromeVisible = false
    @State private var showReaderOpeningIndicator = false
    @State private var preparingDeviceLibrary = true
    @State private var preparingServerCatalog: Bool
    @State private var readingConnectionGeneration = 0
    @State private var selectedTab: Tab = .library
    @State private var reselections: [Tab: Int] = [:]
    private let isPreview: Bool

    init(model: AppModel? = nil, isPreview: Bool = false) {
        let initialModel = model ?? AppModel(preloadSavedSession: !isPreview)
        _model = State(initialValue: initialModel)
        _preparingServerCatalog = State(initialValue: !isPreview && initialModel.isRestoringSession)
        self.isPreview = isPreview
    }

    private var effectiveColorScheme: ColorScheme {
        model.appPreferences.appearance.colorScheme ?? systemColorScheme
    }

    private var readingTabRefresh: ReadingTabRefresh? {
        guard scenePhase == .active else { return nil }
        return ReadingTabRefresh(tab: selectedTab, connectionGeneration: readingConnectionGeneration,
                                 archiveAccount: selectedTab == .archive ? model.server?.account : nil)
    }

    private func refreshVisibleReadingTab(returningFromReader: Bool = false) async {
        guard !isPreview, scenePhase == .active, !Task.isCancelled,
              model.publication == nil, model.openingBook == nil else { return }
        switch selectedTab {
        case .library:
            await model.refreshVisibleLibrary(allowRecentRefresh: returningFromReader)
        case .archive:
            await model.refreshArchive(includeRecentReading: !model.hasFreshRecentReading)
        case .settings:
            break
        }
    }

    private func refreshReadingSummaryAfterWrite() async {
        guard !Task.isCancelled else { return }
        if selectedTab == .archive, scenePhase == .active, model.publication == nil, !model.archiveRefreshing {
            await model.refreshArchive(includeRecentReading: false)
        } else {
            try? model.refreshReadingSummary()
        }
    }

    private func flushReadingWrites(retryOrdersNow: Bool = false) async {
        if await model.flushPendingSync(retryOrdersNow: retryOrdersNow) {
            await refreshReadingSummaryAfterWrite()
        }
    }

    private func watchReadingConnectivity() async {
        guard !isPreview else { return }
        let monitor = NWPathMonitor()
        let (updates, continuation) = AsyncStream<Bool>.makeStream(bufferingPolicy: .bufferingNewest(1))
        monitor.pathUpdateHandler = { path in continuation.yield(path.status == .satisfied) }
        monitor.start(queue: DispatchQueue(label: "BookDock.ReadingConnectivity"))
        defer { monitor.cancel() }
        var previous: Bool?
        for await connected in updates {
            if previous == false, connected { readingConnectionGeneration += 1 }
            previous = connected
        }
    }

    var body: some View {
        tabContent
            .environment(\.locale, model.appPreferences.language.locale)
            .environment(\.colorScheme, effectiveColorScheme)
            .environment(\.showBookDockToast, BookDockToastAction { style, text in
                model.showToast(style, text)
            })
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
                ReadingLiveActivityController.shared.cleanupOrphanedActivities()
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
            .onOpenURL { url in
                if model.handleWidgetDeepLink(url) { return }
                Task { await model.receiveExternalBook(url) }
            }
            .onChange(of: model.pendingWidgetDeepLink) { _, link in
                guard let link else { return }
                switch link {
                case .archive:
                    selectedTab = .archive
                    model.pendingWidgetDeepLink = nil
                case .archiveGoals, .archiveStats:
                    selectedTab = .archive
                case .book, .readerStopTimer:
                    model.pendingWidgetDeepLink = nil
                }
            }
            .task {
                guard !isPreview else { return }
                defer { preparingServerCatalog = false }
                ReaderWebViewWarmup.prewarm()
                await model.restoreServer()
            }
            .task(id: preparingServerCatalog) {
                guard preparingServerCatalog else { return }
                // Release the on-device shelf while a slow initial server request continues.
                do { try await Task.sleep(for: .seconds(2)) } catch { return }
                preparingServerCatalog = false
            }
            .onChange(of: model.serverBookListing != .none, initial: true) { _, available in
                if available { preparingServerCatalog = false }
            }
            .task(id: model.deviceTimerExpiry) {
                guard !isPreview, let expiry = model.deviceTimerExpiry else { return }
                do { try await Task.sleep(for: .milliseconds(max(0, expiry - AutomaticReadingTimer.now))) } catch { return }
                await refreshReadingSummaryAfterWrite()
            }
            .task(id: model.server?.account.map { ReadingContent.hash([$0.instance.absoluteString, $0.id]) }) {
                guard model.server != nil else { return }
                if scenePhase == .active, let server = model.server {
                    ReadingOrderSync.shared.resume(on: server, immediately: true)
                }
                await model.refreshUnreadNotifications()
                while !Task.isCancelled {
                    if scenePhase == .active {
                        await flushReadingWrites()
                    }
                    try? await Task.sleep(for: .seconds(8))
                }
            }
            .onChange(of: scenePhase) { _, phase in
                if phase == .active {
                    try? model.reloadIncomingBooks()
                    Task {
                        await model.refreshUnreadNotifications()
                    }
                } else if phase == .background {
                    model.scheduleWidgetSnapshotSync(immediate: true)
                }
            }
            .task(id: scenePhase == .active ? readingConnectionGeneration : nil) {
                guard !isPreview, scenePhase == .active else { return }
                await flushReadingWrites(retryOrdersNow: true)
            }
            .task(id: readingTabRefresh) { await refreshVisibleReadingTab() }
            .task { await watchReadingConnectivity() }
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
                readerChromeVisible = false
                showReaderOpeningIndicator = false
                Task { await refreshVisibleReadingTab(returningFromReader: true) }
            }) {
                ZStack {
                    if let book = model.publication {
                        ReadingScreen(publication: book, server: model.server, remoteStore: model.remoteStore,
                                      readingConnectionGeneration: readingConnectionGeneration,
                                      allowsServerResourceUpload: model.allowsServerResourceUpload,
                                      shareAuthor: model.shareAuthorIdentity, systemColorScheme: effectiveColorScheme,
                                      automaticTimingEnabled: model.appPreferences.automaticReadingTimer,
                                      chromeVisible: $readerChromeVisible,
                                      showOpeningIndicator: showReaderOpeningIndicator,
                                      onAutomaticTimingChanged: { enabled in
                                          model.appPreferences.automaticReadingTimer = enabled
                                      }) {
                            model.dismissReader()
                        }
                        .id(book.id)
                    } else if let book = model.openingBook {
                        let theme = model.server.flatMap { server -> ReaderTheme? in
                            guard let account = server.account else { return nil }
                            let bookKey = ReadingContent.serverBookKey(instance: account.instance, accountID: account.id, bookVersionID: book.id)
                            return (server.cachedReaderTheme(account: account) ?? ReaderTheme()).withDeviceAppearance(bookKey: bookKey)
                        } ?? ReaderTheme()
                        ZStack {
                            theme.openingBackground(systemDark: effectiveColorScheme == .dark)
                                .ignoresSafeArea()
                                .contentShape(Rectangle())
                                .onTapGesture { readerChromeVisible.toggle() }
                            if showReaderOpeningIndicator {
                                ReaderLoadingIndicator(status: bookDockText("正在打开…"))
                                    .transition(.opacity)
                            }
                        }
                        .overlay(alignment: .topLeading) {
                            if readerChromeVisible {
                                ReaderCloseButton(action: model.dismissReader)
                                    .padding(.leading, 16)
                                    .padding(.top, 6)
                            }
                        }
                        .accessibilityAction(.escape, model.dismissReader)
                    }
                }
                .preferredColorScheme(model.appPreferences.appearance.colorScheme)
                .readerZoomTransition(sourceID: model.readerTransitionSourceID, in: readerTransitionNamespace)
                .task {
                    // Keep the delay across the handoff from the server to the reader.
                    do {
                        try await Task.sleep(for: .milliseconds(350))
                        try Task.checkCancellation()
                        withAnimation(reduceMotion ? nil : .easeIn(duration: 0.15)) {
                            showReaderOpeningIndicator = true
                        }
                    } catch {}
                }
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
        TabView(selection: Binding(get: { selectedTab }, set: { tab in
            if tab == selectedTab {
                reselections[tab, default: 0] += 1
            } else {
                selectedTab = tab
            }
        })) {
            LibraryView(
                model: model,
                preparingDeviceLibrary: preparingDeviceLibrary && !isPreview,
                preparingServerCatalog: preparingServerCatalog
            )
                .environment(\.tabReselection, reselections[.library, default: 0])
                .tabItem {
                    Label(bookDockText("书库"), systemImage: "books.vertical")
                }
                .tag(Tab.library)

            ArchiveView(model: model, isPreview: isPreview)
                .environment(\.tabReselection, reselections[.archive, default: 0])
                .tabItem {
                    Label(bookDockText("档案"), systemImage: "book.pages")
                }
                .tag(Tab.archive)

            SettingsView(model: model, showConnectSheet: $showConnectSheet)
                .tint(nil as Color?)
                .environment(\.tabReselection, reselections[.settings, default: 0])
                .tabItem {
                    Label(bookDockText("设置"), systemImage: "gearshape")
                }
                .badge(model.unreadNotificationCount)
                .tag(Tab.settings)
        }
        .modifier(SidebarAdaptableTabViewModifier())
        .tint(.primary)
        .background {
            if model.publication == nil && !showConnectSheet {
                Group {
                    Button("") { selectedTab = .library }
                        .keyboardShortcut("1", modifiers: .command)
                    Button("") { selectedTab = .archive }
                        .keyboardShortcut("2", modifiers: .command)
                    Button("") { selectedTab = .settings }
                        .keyboardShortcut("3", modifiers: .command)
                }
                .opacity(0)
                .allowsHitTesting(false)
                .accessibilityHidden(true)
            }
        }
    }
}

private struct SidebarAdaptableTabViewModifier: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 18.0, *) {
            content.tabViewStyle(.sidebarAdaptable)
        } else {
            content
        }
    }
}

#if DEBUG
#Preview("主界面（含底部 Tab）") {
    RootTabView(model: .preview(), isPreview: true)
}
#endif
