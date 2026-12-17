import SwiftUI

struct RootTabView: View {
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.colorScheme) private var systemColorScheme
    @State private var model: AppModel
    @State private var showConnectSheet = false
    @State private var showOpeningIndicator = false
    private let isPreview: Bool

    init(model: AppModel? = nil, isPreview: Bool = false) {
        _model = State(initialValue: model ?? AppModel())
        self.isPreview = isPreview
    }

    private var effectiveColorScheme: ColorScheme {
        model.appPreferences.appearance.colorScheme ?? systemColorScheme
    }

    var body: some View {
        tabContent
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
                model.reloadDeviceBooks()
                try? model.reloadIncomingBooks()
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
                        await model.flushPendingSync()
                        await model.refreshUnreadNotifications()
                    }
                }
            }
            .sheet(isPresented: $showConnectSheet) {
                ServerConnectSheet(model: model)
            }
            .fullScreenCover(isPresented: Binding(
                get: { model.publication != nil || model.openingBookTitle != nil },
                set: { if !$0 { model.dismissReader() } }
            ), onDismiss: {
                model.closeReader()
            }) {
                if let book = model.publication {
                    ReadingScreen(publication: book, server: model.server, remoteStore: model.remoteStore, systemColorScheme: effectiveColorScheme,
                                  automaticTimingEnabled: model.appPreferences.automaticReadingTimer) {
                        model.dismissReader()
                    }
                    .id(book.id)
                } else if let title = model.openingBookTitle {
                    let isDark = effectiveColorScheme == .dark
                    let bgKey = "bookdock.reader.lastGlobalBg.\(isDark ? "dark" : "light")"
                    let fallback = UserDefaults.standard.string(forKey: bgKey).flatMap(ReaderControls.Layout.color)
                        ?? (isDark ? ReaderAppearance.Palette.night.swatchColor : ReaderAppearance.Palette.paper.swatchColor)
                    ZStack {
                        fallback.ignoresSafeArea()
                        if showOpeningIndicator {
                            VStack(spacing: 14) {
                                Text(title).font(.headline).lineLimit(1)
                                ProgressView(bookDockText("正在打开…"))
                                Button(bookDockText("取消")) { model.dismissReader() }
                                    .font(.subheadline)
                            }
                            .padding(20)
                            .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                            .padding()
                            .transition(.opacity)
                        }
                    }
                    .task(id: model.openingBookTitle) {
                        showOpeningIndicator = false
                        try? await Task.sleep(nanoseconds: 650_000_000)
                        if !Task.isCancelled && model.publication == nil && model.openingBookTitle != nil {
                            withAnimation(.easeIn(duration: 0.15)) {
                                showOpeningIndicator = true
                            }
                        }
                    }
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
