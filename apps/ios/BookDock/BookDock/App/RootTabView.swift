import Network
import SwiftUI
import UIKit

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

@MainActor
private final class RootScrollViewRef {
    weak var scrollView: UIScrollView?
}

private struct RootScrollViewRefKey: EnvironmentKey {
    static let defaultValue: RootScrollViewRef? = nil
}

extension EnvironmentValues {
    fileprivate var rootScrollViewRef: RootScrollViewRef? {
        get { self[RootScrollViewRefKey.self] }
        set { self[RootScrollViewRefKey.self] = newValue }
    }
}

private struct RootScrollViewAnchorProbe: UIViewRepresentable {
    @Environment(\.rootScrollViewRef) private var scrollViewRef

    func makeUIView(context: Context) -> ProbeView {
        let view = ProbeView()
        view.isHidden = true
        view.isUserInteractionEnabled = false
        view.scrollViewRef = scrollViewRef
        return view
    }

    func updateUIView(_ uiView: ProbeView, context: Context) {
        uiView.scrollViewRef = scrollViewRef
        uiView.attachScrollView()
    }

    final class ProbeView: UIView {
        weak var scrollViewRef: RootScrollViewRef?

        override func didMoveToSuperview() {
            super.didMoveToSuperview()
            attachScrollView()
        }

        override func didMoveToWindow() {
            super.didMoveToWindow()
            attachScrollView()
        }

        func attachScrollView() {
            guard let scrollViewRef else { return }
            var current = superview
            while let view = current {
                if let scrollView = view as? UIScrollView {
                    scrollViewRef.scrollView = scrollView
                    return
                }
                current = view.superview
            }
        }
    }
}

extension View {
    @ViewBuilder
    func rootScrollAnchor() -> some View {
        if #available(iOS 18.0, *) {
            id(RootScrollAnchor.top)
        } else {
            id(RootScrollAnchor.top).background {
                RootScrollViewAnchorProbe()
                    .frame(width: 0, height: 0)
                    .allowsHitTesting(false)
                    .accessibilityHidden(true)
            }
        }
    }
}

struct RootScrollModifier: ViewModifier {
    @Environment(\.tabReselection) private var reselection
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var returningToTop = false
    var atTop: () -> Bool = { false }
    var refresh: (() -> Void)? = nil

    func body(content: Content) -> some View {
        ScrollViewReader { proxy in
            content.onChange(of: reselection) {
                guard !returningToTop else { return }
                if atTop(), let refresh {
                    refresh()
                    return
                }
                if reduceMotion {
                    proxy.scrollTo(RootScrollAnchor.top, anchor: .top)
                    return
                }
                returningToTop = true
                withAnimation(.easeOut(duration: 0.3), completionCriteria: .logicallyComplete) {
                    proxy.scrollTo(RootScrollAnchor.top, anchor: .top)
                } completion: {
                    returningToTop = false
                }
            }
        }
    }
}

struct RootScrollTrackingModifier: ViewModifier {
    let refresh: () -> Void
    @State private var atTop = false
    @State private var scrollViewRef = RootScrollViewRef()

    func body(content: Content) -> some View {
        if #available(iOS 18.0, *) {
            content
                .onScrollGeometryChange(for: Bool.self) { geometry in
                    geometry.contentOffset.y + geometry.contentInsets.top <= 1
                } action: { _, value in
                    atTop = value
                }
                .modifier(RootScrollModifier(atTop: { atTop }, refresh: refresh))
        } else {
            content
                .environment(\.rootScrollViewRef, scrollViewRef)
                .modifier(RootScrollModifier(
                    atTop: {
                        // iOS 17 lacks onScrollGeometryChange. Read the offset at tap time.
                        guard let scrollView = scrollViewRef.scrollView else { return false }
                        return scrollView.contentOffset.y + scrollView.adjustedContentInset.top <= 1
                    },
                    refresh: refresh
                ))
        }
    }
}

struct TabRefreshModifier: ViewModifier {
    @Binding var isRefreshing: Bool
    var minimumDuration: Duration = .milliseconds(450)
    let action: () async -> Void

    func body(content: Content) -> some View {
        content
            .overlay(alignment: .top) {
                if isRefreshing {
                    ProgressView()
                        .padding(8)
                        .background(.regularMaterial, in: Circle())
                        .padding(.top, 8)
                        .allowsHitTesting(false)
                        .transition(.opacity.combined(with: .scale(scale: 0.9)))
                }
            }
            .animation(.easeOut(duration: 0.15), value: isRefreshing)
            .task(id: isRefreshing) {
                guard isRefreshing else { return }
                defer { isRefreshing = false }
                let clock = ContinuousClock()
                let start = clock.now
                await action()
                let elapsed = start.duration(to: clock.now)
                if elapsed < minimumDuration, !Task.isCancelled {
                    try? await Task.sleep(for: minimumDuration - elapsed)
                }
            }
    }
}

private struct TabBarReselectionBridge: UIViewControllerRepresentable {
    let onReselectIndex: (Int) -> Void

    func makeUIViewController(context: Context) -> ObserverController {
        let controller = ObserverController()
        controller.onReselectIndex = onReselectIndex
        return controller
    }

    func updateUIViewController(_ uiViewController: ObserverController, context: Context) {
        uiViewController.onReselectIndex = onReselectIndex
        uiViewController.installDelegateIfNeeded()
    }

    static func dismantleUIViewController(_ uiViewController: ObserverController, coordinator: ()) {
        uiViewController.removeDelegateIfNeeded()
    }

    final class ObserverController: UIViewController {
        var onReselectIndex: ((Int) -> Void)?
        private weak var hookedTabBarController: UITabBarController?
        private var delegateProxy: TabBarReselectionDelegateProxy?

        override func viewDidLoad() {
            super.viewDidLoad()
            view.isHidden = true
            view.isUserInteractionEnabled = false
        }

        override func didMove(toParent parent: UIViewController?) {
            super.didMove(toParent: parent)
            installDelegateIfNeeded()
        }

        override func viewDidAppear(_ animated: Bool) {
            super.viewDidAppear(animated)
            installDelegateIfNeeded()
        }

        func installDelegateIfNeeded() {
            guard let tabBarController = findTabBarController() else { return }
            if let proxy = tabBarController.delegate as? TabBarReselectionDelegateProxy {
                proxy.onReselectIndex = onReselectIndex
                return
            }
            let proxy = TabBarReselectionDelegateProxy(
                originalDelegate: tabBarController.delegate,
                onReselectIndex: onReselectIndex
            )
            hookedTabBarController = tabBarController
            delegateProxy = proxy
            tabBarController.delegate = proxy
        }

        func removeDelegateIfNeeded() {
            if let tabBarController = hookedTabBarController,
               let proxy = delegateProxy,
               tabBarController.delegate === proxy {
                tabBarController.delegate = proxy.originalDelegate
            }
            hookedTabBarController = nil
            delegateProxy = nil
        }

        private func findTabBarController() -> UITabBarController? {
            if let tbc = tabBarController { return tbc }
            var current: UIViewController? = parent
            while let vc = current {
                if let tbc = vc as? UITabBarController { return tbc }
                if let tbc = vc.tabBarController { return tbc }
                current = vc.parent
            }
            return nil
        }
    }
}

private final class TabBarReselectionDelegateProxy: NSObject, UITabBarControllerDelegate {
    weak var originalDelegate: (any UITabBarControllerDelegate)?
    var onReselectIndex: ((Int) -> Void)?

    init(
        originalDelegate: (any UITabBarControllerDelegate)?,
        onReselectIndex: ((Int) -> Void)?
    ) {
        self.originalDelegate = originalDelegate
        self.onReselectIndex = onReselectIndex
        super.init()
    }

    override func responds(to aSelector: Selector!) -> Bool {
        if super.responds(to: aSelector) { return true }
        return originalDelegate?.responds(to: aSelector) ?? false
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        if let originalDelegate, originalDelegate.responds(to: aSelector) {
            return originalDelegate
        }
        return super.forwardingTarget(for: aSelector)
    }

    func tabBarController(
        _ tabBarController: UITabBarController,
        shouldSelect viewController: UIViewController
    ) -> Bool {
        let wasAlreadySelected = (viewController === tabBarController.selectedViewController)
        let allowed = originalDelegate?.tabBarController?(tabBarController, shouldSelect: viewController) ?? true
        if allowed, wasAlreadySelected,
           let index = tabBarController.viewControllers?.firstIndex(of: viewController) {
            onReselectIndex?(index)
        }
        return allowed
    }
}

struct RootTabView: View {
    private enum Tab: Hashable {
        case library, archive, settings
    }

    private static let tabOrder: [Tab] = [.library, .archive, .settings]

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
    @State private var lastReselectionTimes: [Tab: ContinuousClock.Instant] = [:]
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
                        ReadingScreen(publication: book, model: model, server: model.server, remoteStore: model.remoteStore,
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

    private func reselect(_ tab: Tab) {
        let now = ContinuousClock.now
        if let last = lastReselectionTimes[tab], last.duration(to: now) < .milliseconds(150) {
            return
        }
        lastReselectionTimes[tab] = now
        reselections[tab, default: 0] += 1
    }

    private var tabContent: some View {
        TabView(selection: Binding(get: { selectedTab }, set: { tab in
            if tab == selectedTab {
                reselect(tab)
            } else {
                selectedTab = tab
            }
        })) {
            LibraryView(
                model: model,
                preparingDeviceLibrary: preparingDeviceLibrary && !isPreview,
                preparingServerCatalog: preparingServerCatalog
            )
                .background {
                    // SwiftUI on iOS 17 does not reliably invoke TabView's selection setter on reselection.
                    if #unavailable(iOS 18.0) {
                        TabBarReselectionBridge { index in
                            guard Self.tabOrder.indices.contains(index) else { return }
                            reselect(Self.tabOrder[index])
                        }
                        .frame(width: 0, height: 0)
                        .allowsHitTesting(false)
                        .accessibilityHidden(true)
                    }
                }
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
