import AVKit
import Combine
import OSLog
import SwiftUI
import UIKit
import UniformTypeIdentifiers

func readerPanelBackground(for colorScheme: ColorScheme, grouped: Bool = true) -> Color {
    let systemColor = grouped ? UIColor.systemGroupedBackground : UIColor.systemBackground
    let traits = UITraitCollection {
        $0.userInterfaceStyle = colorScheme == .dark ? .dark : .light
        $0.userInterfaceLevel = .elevated
    }
    return Color(uiColor: systemColor.resolvedColor(with: traits))
}

@Observable
final class ReaderToastState {
    var message: ToastMessage?
    private var hideTask: Task<Void, Never>?

    func show(_ text: String, style: ToastMessage.Style = .info) {
        hideTask?.cancel()
        withAnimation(.easeInOut(duration: 0.2)) {
            message = ToastMessage(style: style, text: text)
        }
        hideTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(2.6))
            guard !Task.isCancelled else { return }
            withAnimation(.easeInOut(duration: 0.2)) {
                message = nil
            }
        }
    }
}

private struct ReaderToastOverlay: View {
    let state: ReaderToastState
    let topPadding: CGFloat

    var body: some View {
        if let toast = state.message {
            VStack {
                ToastBanner(message: toast)
                    .padding(.top, topPadding)
                    .allowsHitTesting(false)
                Spacer()
            }
            .transition(.move(edge: .top).combined(with: .opacity))
        }
    }
}

struct ReadingCompletionSummary {
    let status: ReaderReadStatus
    let durationSeconds: Int
    let readingDays: Int
    let annotationCount: Int
    let firstReadingDate: String?
    let hasCompleteStatistics: Bool
}

struct ReaderEndOfBookState: Encodable {
    let title: String
    let finished: Bool
    let finishedTitle: String
    let endTitle: String
    let achievementLabel: String
    let finishedRankPrefix: String
    let finishedRankText: String
    let durationLabel: String
    let daysLabel: String
    let notesLabel: String
    let hoursUnit: String
    let minutesUnit: String
    let daysUnit: String
    let notesUnit: String
    let finishLabel: String
    let busyLabel: String
    let closeLabel: String
    let durationHours: Int
    let durationMinutes: Int
    let readingDays: Int
    let annotationCount: Int
    let statsPending: Bool
    let startedText: String?
    let canReview: Bool
    let reviewRating: Double?
    let reviewTitle: String?
    let reviewLabel: String
    let busy: Bool
}

struct ReadingScreen: View {
    let publication: ReadingPublication
    var model: AppModel? = nil
    let server: BookDockServer?
    let remoteStore: RemoteReadingStore?
    var readingConnectionGeneration = 0
    var allowsServerResourceUpload = false
    var shareAuthor: ShareAuthorIdentity = .fallback
    var systemColorScheme: ColorScheme? = nil
    var automaticTimingEnabled = true
    @Binding var chromeVisible: Bool
    let showOpeningIndicator: Bool
    var onAutomaticTimingChanged: (Bool) -> Void = { _ in }
    let onClose: () -> Void

    @Environment(\.colorScheme) var colorScheme
    @Environment(\.accessibilityReduceMotion) var reduceMotion
    @Environment(\.scenePhase) var scenePhase
    @Environment(\.undoManager) var undoManager
    @StateObject var controls = ReaderControls()
    @StateObject var sleepTimer = ReaderSleepTimer()
    @StateObject var mediaOverlayPlayer = ReaderMediaOverlayPlayer()
    @State var initialized = false
    @State var showLoadingIndicator = false
    @State var failure: String?
    @State var toastState = ReaderToastState()
    @State var navigationFailed = false
    @State var showNavigationRetry = false
    @State var panel: Panel?
    @State var records = ReaderDeviceRecords()
    @State var progress: ReaderProgress?
    @State var pendingPosition: String?
    @State var lastRecordedAnchor: ReaderAnchor?
    @State var displayedProgressVersion: Int?
    @State var attemptedProgressVersion: Int?
    @State var syncedPositionTask: Task<Void, Never>?
    @State var appearance = ReaderAppearance()
    @State var showHeaderFooter = ReaderPreferencesStore.loadShowHeaderFooter()
    @State var theme: ReaderTheme?
    @State var localFontOrder: [String] = ReaderTheme.deviceFontOrder
    @State var deletion: ReaderThemeDeletion?
    @State var trial: ReaderTrial?
    @State var resumeTrial: ReaderTrial?
    @State var awaitingTrialPanelDismissal = false
    @State var trialTheme: ReaderTheme?
    @State var trialAccount: ServerAccount?
    @State var presetWrite: Task<Void, Never>?
    @State var presetWriteVersion = 0
    @State var query = ""
    @State var lastSubmittedQuery = ""
    @State var selectedSearchMatchID: String?
    @State var searchResultScrollPosition: String?
    @State var searchResultScrollOffset: CGFloat?
    @State var searchNavigatorVisible = false
    @State var searchNavigationPending = false
    @State var contentsTab: ReaderContentsSheet.Tab = .contents
    @State var collapsedChapters: Set<Int> = []
    @State var chapterScrollPosition: Int?
    @State var chapterScrollOffset: CGFloat?
    @State var lastPositionedChapterIndex: Int?
    @State var tocReversedOrder = false
    @State var busy = false
    @State var draft: MarkDraft?
    @State var viewingIdea: ReaderIdeaPopoverItem?
    @State var viewingIdeaList: IdeaListPresentation?
    @State var queuedIdeaHit: ReaderControls.IdeaHitEvent?
    @State var queuedPopoverAction: PopoverFollowUp?
    @State var remoteIdeas: [ReaderIdea] = []
    @State var queuedDraft: MarkDraft?
    @State var manualSessionID = UUID().uuidString
    @State var manualFragments: [ReadingTimeFragment] = []
    @State var manualSegmentStart = 0
    @State var timerStart: Date?
    @State var timerUptime: TimeInterval?
    @State var timerAccumulatedSeconds: TimeInterval = 0
    @State var timerIsPaused = false
    @State var manualStartAnchor: ReaderAnchor?
    @State var replacementRules: [ReaderReplacementRule]?
    @State var replacementRefreshID = UUID()
    @State var hasPresentedPublication = false
    @State var hasUserNavigated = false
    @State var replacementVersion = 0
    @State var replacementCounts: [String: Int] = [:]
    @State var replacementCountsKey: String?
    @State var lastContentProcessRecoveryAt: Date?
    @State var speechState: ReaderSpeech.State = .idle
    @State var pendingTime: ReaderTime?
    @State var timeZone = TimeZone.current
    @State var automaticTimer = AutomaticReadingTimer()
    @State var readerVisible = false
    @State var mediaPlayback: MediaPlayback?
    @State var viewingImage: ReaderPublicationImage?
    @State var timerClaimAt: Int?
    @State var lastClaimRequestAt = 0
    @State var leaseGeneration = 0
    @State var timerFocusID = UUID()
    @State var pendingReadingJump: ReaderAnchor?
    @State var completionLedger: BookDockServer.ReadingBookOverview.Ledger?
    @State var completionFinishedBooksCount: Int?
    @State var completionReviewContext: InstanceReviewContext?
    @State var completionDeviceReview: DeviceBookReview?
    @State var endReviewEditor: EndReviewEditorPresentation?
    @State var bookOverview: BookDockServer.ReadingBookOverview?
    @State var completionRequest = UUID()
    @State var readingWordsPerMinute: Double?
    @State var finishAfterSavingTime = false
    @State var autoReadingPrefs = ReaderPreferencesStore.loadAutoReadingPreferences()
    @State var speechPrefs = ReaderPreferencesStore.loadSpeechPreferences()
    @State var chromePrefs = ReaderPreferencesStore.loadChromePreferences()

    let timerLog = BookDockLog.timer
    let readerLog = BookDockLog.reader

    var speechPlaying: Bool { speechState == .playing || speechState == .preparing }

    var selectedSearchResultIndex: Int? {
        guard let selectedSearchMatchID else { return nil }
        return controls.matches.firstIndex { $0.id == selectedSearchMatchID }
    }

    var searchHighlightsVisible: Bool {
        guard controls.ready else { return false }
        if panel == .contents { return contentsTab == .search }
        return searchNavigatorVisible
    }

    enum Panel: String, Identifiable {
        case contents, appearance, trialEditor, notes, data, autoReading, speech, mediaOverlay, ai
        var id: String { rawValue }
    }

    struct EndReviewEditorPresentation: Identifiable {
        let id = UUID()
        let mode: BookReviewEditorSheet.Mode
    }

    struct IdeaListPresentation: Identifiable {
        let id = UUID()
        let items: [ReaderIdeaPopoverItem]
    }

    enum PopoverFollowUp {
        case draft(MarkDraft)
        case share(ShareDraft)
        case delete(ReaderMark)
        case detail(ReaderIdeaPopoverItem)
        case list([ReaderIdeaPopoverItem])
    }

    struct MarkDraft: Identifiable {
        let id = UUID()
        let anchor: ReaderAnchor?
        let existing: ReaderMark?
        var text: String
        var popoverRect: CGRect? = nil
        var overlappingHighlights: [ReaderControls.AnnotationHit] = []
    }

    struct MediaPlayback: Identifiable {
        let id = UUID()
        let player: AVPlayer
    }

    struct SelectionReplacementDraft: Identifiable {
        let id = UUID()
        let selection: ReaderAnchor
    }

    struct SelectionDraft: Identifiable {
        let id = UUID()
        let selection: ReaderAnchor
    }

    struct ShareDraft: Identifiable {
        let id = UUID()
        let source: ReaderShareSource
    }

    @State var selectionReplacementDraft: SelectionReplacementDraft?
    @State var dictionaryDraft: SelectionDraft?
    @State var translationDraft: SelectionDraft?
    @State var shareDraft: ShareDraft?
    @State var queuedShareDraft: ShareDraft?
    @State var deletingIdeaConfirmation: ReaderMark?
    @State var aiSelection: ReaderAnchor?
    @State var aiChatStore: ReaderAIChatStore?

    var isRemote: Bool {
        if case .server = publication.content { return true }
        return false
    }

    var contentsCoverBook: LibraryBookItem? {
        switch publication.content {
        case .server(let instance, let accountID, let bookVersionID, let revisionID):
            guard server?.account == ServerAccount(instance: instance, id: accountID) else { return nil }
            return .server(
                ServerBook(
                    id: bookVersionID,
                    title: publication.title,
                    format: publication.format,
                    revisionId: revisionID,
                    size: nil,
                    coverKey: publication.coverKey
                ),
                downloaded: publication.usingDownload
            )
        case .device:
            return publication.conversion.map { .device($0, readStatus: publication.readStatus ?? .idle) }
        }
    }

    var deviceRecords: DeviceReadingRecords { DeviceReadingRecords(content: publication.content) }
    var annotationCommands: AnnotationCommands { AnnotationCommands(content: publication.content, remote: remoteStore) }
    var bookmarkActive: Bool { controls.ready && controls.bookmarkState?.id != nil }

    var nearBookEnd: Bool {
        controls.atBookEnd || controls.inLastSection
    }

    var completionSummary: ReadingCompletionSummary? {
        guard nearBookEnd else { return nil }
        let totals = ReaderTime.dailyTotals(records.sessions)
        return ReadingCompletionSummary(
            status: records.status,
            durationSeconds: completionLedger?.totalSeconds ?? totals.values.reduce(0, +),
            readingDays: completionLedger?.readingDays ?? totals.values.filter { $0 >= 60 }.count,
            annotationCount: records.marks.count,
            firstReadingDate: completionLedger?.earliestDate ?? totals.keys.min(),
            hasCompleteStatistics: !isRemote || completionLedger != nil
        )
    }

    var resolvedScrolling: Bool {
        return controls.layout?.scrolling ?? appearance.scrolling
    }

    var effectiveSystemDark: Bool {
        (systemColorScheme ?? colorScheme) == .dark
    }

    var endOfBookStateKey: String {
        let reviewTag: String
        if isRemote {
            let own = completionReviewContext?.own
            reviewTag = "\(completionReviewContext?.composer.bookVersionId ?? ""):\(own?.id ?? ""):\(own?.updatedAt ?? 0)"
        } else {
            reviewTag = "device:\(completionDeviceReview?.updatedAt ?? 0):\(completionDeviceReview?.ratingHalves ?? -1)"
        }
        return [
            controls.ready ? "ready" : "loading",
            nearBookEnd ? "end" : "body",
            records.status.rawValue,
            String(records.sessions.count),
            String(records.marks.count),
            String(completionLedger?.totalSeconds ?? -1),
            String(completionLedger?.readingDays ?? -1),
            String(completionFinishedBooksCount ?? -1),
            reviewTag,
            busy ? "busy" : "idle",
        ].joined(separator: "-")
    }

    func formatEndOfBookDate(_ raw: String?) -> String? {
        guard let raw, !raw.isEmpty else { return nil }
        let parts = raw.split(separator: "-")
        if parts.count == 3, let month = Int(parts[1]), let day = Int(parts[2]), month >= 1, day >= 1 {
            let template = bookDockText("%lld月%lld日")
            return String(format: template, month, day)
        }
        return raw
    }

    func syncEndOfBookState() {
        guard controls.ready else { return }
        let summary = completionSummary
        let total = max(0, summary?.durationSeconds ?? 0)
        let hours = total / 3_600
        let rawMinutes = (total % 3_600) / 60
        let effectiveMinutes = hours > 0 ? rawMinutes : (total > 0 ? max(1, rawMinutes) : 0)
        let isFinished = summary?.status == .finished
        let finishedCount = completionFinishedBooksCount ?? 0
        let finishedRank = max(1, finishedCount + (isFinished ? 0 : 1))
        let rankUnit = bookDockText("本")
        let isChinese = Locale.preferredLanguages.first?.lowercased().hasPrefix("zh") ?? true
        let finishedRankText = isChinese ? "\(finishedRank) \(rankUnit)" : "\(finishedRank)"

        let canReview: Bool
        let reviewRating: Double?
        let reviewTitle: String?
        let hasOwnReview: Bool
        if isRemote {
            canReview = completionReviewContext?.composer.bookVersionId != nil
            let own = completionReviewContext?.own
            hasOwnReview = own != nil
            reviewRating = own?.rating
            let trimmedTitle = own?.title?.trimmingCharacters(in: .whitespacesAndNewlines)
            reviewTitle = trimmedTitle?.isEmpty == false ? trimmedTitle : nil
        } else {
            canReview = true
            hasOwnReview = completionDeviceReview != nil
            reviewRating = completionDeviceReview?.rating
            let trimmedTitle = completionDeviceReview?.title.trimmingCharacters(in: .whitespacesAndNewlines)
            reviewTitle = trimmedTitle?.isEmpty == false ? trimmedTitle : nil
        }

        let startedFormatted = formatEndOfBookDate(summary?.firstReadingDate)
        controls.command("setEndOfBookState", ReaderEndOfBookState(
            title: publication.title,
            finished: isFinished,
            finishedTitle: bookDockText("已读完"),
            endTitle: bookDockText("全书完"),
            achievementLabel: bookDockText("阅读成就"),
            finishedRankPrefix: bookDockText("读完的第"),
            finishedRankText: finishedRankText,
            durationLabel: bookDockText("累计时长"),
            daysLabel: bookDockText("阅读天数"),
            notesLabel: bookDockText("想法笔记"),
            hoursUnit: bookDockText("小时"),
            minutesUnit: bookDockText("分钟"),
            daysUnit: bookDockText("天"),
            notesUnit: bookDockText("条"),
            finishLabel: bookDockText("标记为已读完"),
            busyLabel: bookDockText("正在标记…"),
            closeLabel: bookDockText("返回书库"),
            durationHours: hours,
            durationMinutes: effectiveMinutes,
            readingDays: summary?.readingDays ?? 0,
            annotationCount: summary?.annotationCount ?? records.marks.count,
            statsPending: isRemote && completionLedger == nil,
            startedText: startedFormatted.map { bookDockText("%@ 开始阅读").replacingOccurrences(of: "%@", with: $0) },
            canReview: canReview,
            reviewRating: reviewRating,
            reviewTitle: reviewTitle,
            reviewLabel: hasOwnReview ? bookDockText("我的书评") : bookDockText("写书评"),
            busy: busy
        ))
    }

    var openingTheme: ReaderTheme {
        let cached = server.flatMap { server -> ReaderTheme? in
            guard let account = server.account,
                  !isRemote || (try? server.readingScope(publication.content)) != nil else { return nil }
            return server.cachedReaderTheme(account: account)
        }
        return (cached ?? ReaderTheme()).withDeviceAppearance(bookKey: publication.content.bookKey)
    }

    @ViewBuilder
    var readingContent: some View {
        let background = (controls.ready ? controls.layout?.background : nil)
            ?? (trialTheme ?? theme ?? openingTheme).openingBackground(systemDark: effectiveSystemDark)
        let showProgress = controls.ready
            ? showLoadingIndicator && (controls.sectionLoading || controls.jumping)
            : showOpeningIndicator
        let loadingStatus: String.LocalizationValue = controls.ready ? "正在加载章节…" : "正在打开…"
        ZStack {
            background
                .ignoresSafeArea()
                .contentShape(Rectangle())
                .onTapGesture { chromeVisible.toggle() }
                .allowsHitTesting(!controls.ready && failure == nil)

            if initialized && failure == nil {
                PublicationReader(
                    publication: publication,
                    controls: controls,
                    appearance: appearance,
                    progress: progress,
                    pendingPosition: controls.conversionPosition ?? publication.startAnchor ?? pendingPosition,
                    theme: trialTheme ?? theme,
                    server: server,
                    onFailure: { failure = $0 },
                    onContentProcessTerminated: {
                        guard failure == nil else { return }
                        let now = Date()
                        if let last = lastContentProcessRecoveryAt, now.timeIntervalSince(last) < 30 {
                            controls.ready = false
                            failure = bookDockText("阅读页面未能恢复，请重新打开书籍。")
                            return
                        }
                        lastContentProcessRecoveryAt = now
                        controls.speech.stop()
                        controls.stopAutoReading()
                        controls.preparePublicationReload()
                        replacementVersion += 1
                    },
                    onTapZone: handleTapZone,
                    onNavigationFailure: {
                        navigationFailed = true
                        showNavigationRetry = true
                    },
                    onInlineMediaFailure: { showToast(bookDockText("无法播放此音频或视频。"), style: .warning) },
                    onPlayMedia: { item in
                        pauseAutomatic()
                        controls.pauseAutoReading()
                        controls.speech.stop()
                        mediaOverlayPlayer.pause()
                    controls.clearMediaOverlayHighlight()
                        mediaPlayback = MediaPlayback(player: AVPlayer(playerItem: item))
                    },
                    onOpenImage: { image in
                        controls.pauseAutoReading()
                        chromeVisible = false
                        viewingImage = image
                    },
                    onEndOfBookAction: { action in
                        switch action {
                        case "finish": finishReading()
                        case "close": close()
                        case "notes":
                            chromeVisible = false
                            panel = .notes
                        case "stats":
                            chromeVisible = false
                            panel = .data
                        case "review":
                            chromeVisible = false
                            openEndReviewEditor()
                        default: break
                        }
                    },
                    active: scenePhase == .active,
                    replacementRules: replacementRules,
                    readingWordsPerMinute: readingWordsPerMinute,
                    reduceMotion: reduceMotion,
                    chromeVisible: chromeVisible,
                    displayedProgressVersion: displayedProgressVersion
                )
                .id("\(controls.chineseConversion.rawValue):\(controls.cleanReading):\(replacementVersion)")
                .ignoresSafeArea()
                .allowsHitTesting(controls.ready)
                .accessibilityHidden(!controls.ready)
            }

            // WebKit can paint its default canvas before Foliate applies the theme.
            if initialized {
                background
                    .ignoresSafeArea()
                    .opacity(controls.ready ? 0 : 1)
                    .animation(.easeOut(duration: 0.2), value: controls.ready)
                    .allowsHitTesting(false)
            }

            if controls.ready && failure == nil {
                (controls.layout?.background ?? Color(.systemBackground))
                    .ignoresSafeArea()
                    .opacity(controls.jumping ? 0.32 : 0)
                    .animation(.easeOut(duration: 0.15), value: controls.jumping)
                    .allowsHitTesting(false)
            }

            ZStack {
                if showProgress && failure == nil {
                    ReaderLoadingIndicator(status: bookDockText(controls.coverLoading ? "正在加载封面…" : loadingStatus))
                        .transition(.opacity)
                }
            }
            .allowsHitTesting(false)
            .animation(reduceMotion ? nil : .easeOut(duration: 0.2), value: controls.ready)

            if let failure {
                ContentUnavailableView {
                    Label(bookDockText("无法打开书籍"), systemImage: "exclamationmark.triangle")
                } description: {
                    Text(failure)
                } actions: {
                    Button(bookDockText("重试")) {
                        controls.preparePublicationReload()
                        self.failure = nil
                        replacementVersion += 1
                    }
                    Button(bookDockText("关闭"), action: close)
                }
                .padding()
                .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                .padding()
            } else if controls.ready && !showProgress && showNavigationRetry && !navigationFailed {
                VStack {
                    Spacer()
                    Button {
                        showNavigationRetry = false
                        controls.command("retryNavigation", "")
                    } label: {
                        Label(bookDockText("重试"), systemImage: "arrow.clockwise")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.primary)
                            .padding(.horizontal, 14)
                            .frame(height: 36)
                            .readerGlass(in: Capsule())
                    }
                    .buttonStyle(.plain)
                    .padding(.bottom, chromeVisible ? 88 : 28)
                }
                .transition(.opacity)
            }

            if let selection = controls.selection, dictionaryDraft == nil, translationDraft == nil {
                let selectedSearchText = (selection.text ?? "").split(whereSeparator: \.isWhitespace).joined(separator: " ")
                let revision = publication.content.revisionID
                let existingMark = if let id = controls.selectedMarkID {
                    records.marks.first { $0.id == id }
                } else {
                    records.marks.first { $0.type == .highlight && $0.navigation(in: revision) == selection.cfi }
                }
                ReaderSelectionBubble(
                    rect: controls.selectionRect,
                    geometry: controls.selectionGeometry,
                    busy: busy,
                    existingMark: existingMark,
                    onHighlight: { style, color in
                        if let existingMark {
                            restyleMark(existingMark, style: style.rawValue, color: color.rawValue)
                        } else {
                            do {
                                controls.selectedMarkID = try addMark(.highlight, at: selection, style: style.rawValue, color: color.rawValue)
                                controls.deselectNativeSelection()
                            } catch { showToast(BookDockServer.userFacingMessage(for: error), style: .error) }
                        }
                    },
                    onDelete: existingMark.map { mark in
                        {
                            requestDelete(mark)
                            controls.clearSelection()
                        }
                    },
                    onNote: {
                        let anchorRect = controls.selectionRect
                        let highlightHits: [ReaderControls.AnnotationHit] = if let existingMark, existingMark.type == .highlight {
                            [ReaderControls.AnnotationHit(
                                id: existingMark.id,
                                cfi: selection.cfi,
                                text: selection.text ?? existingMark.text,
                                rect: anchorRect,
                                spineHref: selection.spineHref,
                                textOffset: selection.textOffset,
                                isFriend: false
                            )]
                        } else {
                            []
                        }
                        if let existingMark, existingMark.type == .note {
                            draft = MarkDraft(anchor: selection, existing: existingMark, text: existingMark.note ?? "", popoverRect: anchorRect, overlappingHighlights: highlightHits)
                        } else if let sameRangeNote = records.marks.first(where: {
                            $0.type == .note && $0.navigation(in: revision) == selection.cfi
                        }) {
                            draft = MarkDraft(anchor: selection, existing: sameRangeNote, text: sameRangeNote.note ?? "", popoverRect: anchorRect, overlappingHighlights: highlightHits)
                        } else {
                            draft = MarkDraft(anchor: selection, existing: nil, text: "", popoverRect: anchorRect, overlappingHighlights: highlightHits)
                        }
                        controls.clearSelection()
                    },
                    onCopy: {
                        UIPasteboard.general.string = selection.text
                        controls.clearSelection()
                        showToast(bookDockText("已复制"), style: .success)
                    },
                    onSearch: controls.ready && !selectedSearchText.isEmpty ? {
                        controls.clearSelection()
                        query = selectedSearchText
                        search(selectedSearchText)
                        openContents(.search)
                    } : nil,
                    onDictionary: {
                        dictionaryDraft = SelectionDraft(selection: selection)
                    },
                    onTranslate: {
                        translationDraft = SelectionDraft(selection: selection)
                    },
                    onAskAI: {
                        controls.clearSelection()
                        aiSelection = selection
                        _ = preparedAIChatStore(selection: selection)
                        panel = .ai
                    },
                    onSpeak: controls.ready ? {
                        controls.clearSelection()
                        if startSpeech(fromCFI: selection.cfi) {
                            panel = nil
                            chromeVisible = false
                        } else {
                            panel = .speech
                        }
                    } : nil,
                    onReplace: {
                        controls.clearSelection()
                        selectionReplacementDraft = SelectionReplacementDraft(selection: selection)
                    },
                    onShare: {
                        shareDraft = ShareDraft(source: ReaderShareSource(
                            title: publication.title,
                            author: publication.author,
                            chapter: selection.chapter,
                            excerpt: selection.text ?? "",
                            identity: shareAuthor
                        ))
                        controls.clearSelection()
                    }
                )
                .transition(.opacity)
            }

            let resolvedPopoverItems: [ReaderIdeaPopoverItem] = {
                guard readerVisible, draft == nil, viewingIdea == nil, viewingIdeaList == nil,
                      shareDraft == nil, panel == nil, let event = controls.activeIdeaHit else { return [] }
                let resolved = resolvedIdeaPopoverItems(for: event)
                return resolved.count < 4 ? resolved : []
            }()
            ReaderIdeaPopoverHost(
                items: resolvedPopoverItems,
                overlappingHighlight: controls.activeIdeaHit.flatMap(resolvedOverlappingHighlight(for:)),
                isRemote: isRemote,
                commands: annotationCommands,
                server: server,
                onFocusItem: { item in
                    controls.setFocusedAnnotation(item?.cfi, isFriend: item.map { !$0.own } ?? false)
                },
                onEdit: { mark in
                    let activeEvent = controls.activeIdeaHit
                    let hitRect = activeEvent?.ideas.first(where: { $0.id == mark.id })?.rect ?? activeEvent?.ideas.first?.rect
                    let highlights = activeEvent?.highlights ?? []
                    queuedPopoverAction = .draft(MarkDraft(anchor: nil, existing: mark, text: mark.note ?? "", popoverRect: hitRect, overlappingHighlights: highlights))
                    controls.dismissIdeaPopover()
                },
                onInlineSave: { mark, text, images, visibility in
                    try editMark(mark, text: text, images: images, visibility: visibility)
                },
                onWriteOwnIdea: { anchor in
                    let activeEvent = controls.activeIdeaHit
                    let hitRect = activeEvent?.ideas.first(where: { $0.cfi == anchor.cfi })?.rect ?? activeEvent?.ideas.first?.rect
                    let highlights = activeEvent?.highlights ?? []
                    let revision = publication.content.revisionID
                    let nextDraft: MarkDraft
                    if let existing = records.marks.first(where: {
                        $0.type == .note && $0.navigation(in: revision) == anchor.cfi
                    }) {
                        nextDraft = MarkDraft(anchor: anchor, existing: existing, text: existing.note ?? "", popoverRect: hitRect, overlappingHighlights: highlights)
                    } else {
                        nextDraft = MarkDraft(anchor: anchor, existing: nil, text: "", popoverRect: hitRect, overlappingHighlights: highlights)
                    }
                    queuedPopoverAction = .draft(nextDraft)
                    controls.dismissIdeaPopover()
                },
                onShare: { mark in
                    queuedPopoverAction = .share(ShareDraft(source: ReaderShareSource(
                        title: publication.title,
                        author: publication.author,
                        chapter: mark.chapter,
                        excerpt: mark.text,
                        note: mark.note,
                        identity: shareAuthor,
                        createdAt: mark.createdAt
                    )))
                    controls.dismissIdeaPopover()
                },
                onDelete: { mark in
                    queuedPopoverAction = .delete(mark)
                    controls.dismissIdeaPopover()
                },
                onOpenDetail: { item in
                    queuedPopoverAction = .detail(item)
                    controls.dismissIdeaPopover()
                },
                onOpenAllList: { listItems in
                    queuedPopoverAction = .list(listItems)
                    controls.dismissIdeaPopover()
                },
                onSelectHighlight: { shortcut in
                    let chapter = controls.activeIdeaHit?.chapter ?? shortcut.mark.chapter
                    controls.dismissIdeaPopover()
                    controls.selectedMarkID = shortcut.mark.id
                    controls.selection = ReaderAnchor(
                        cfi: shortcut.hit.cfi,
                        text: shortcut.hit.text,
                        chapter: chapter,
                        spineHref: shortcut.hit.spineHref,
                        textOffset: shortcut.hit.textOffset
                    )
                    controls.selectionRect = shortcut.hit.rect
                },
                onDismiss: {
                    controls.dismissIdeaPopover()
                    runQueuedPopoverActionIfNeeded()
                }
            )

            VStack(spacing: 0) {
                ReaderAutoReadingProgressBar(
                    state: controls.autoReadingState,
                    isScrolling: resolvedScrolling,
                    enabled: autoReadingPrefs.showProgressBar
                )
                Spacer()
            }

            if controls.ready, !chromeVisible, !searchNavigatorVisible, trial == nil,
               speechState != .idle || mediaOverlayPlayer.isActive {
                VStack {
                    Spacer()
                    HStack {
                        Spacer()
                        let isMediaOverlay = mediaOverlayPlayer.isActive
                        ReaderPlaybackCollapsedCapsule(
                            isPlaying: isMediaOverlay ? mediaOverlayPlayer.status == .playing : speechState == .playing,
                            isLoading: isMediaOverlay ? mediaOverlayPlayer.status == .loading : speechState == .preparing,
                            isMediaOverlay: isMediaOverlay,
                            sleepTimer: sleepTimer,
                            onTogglePause: {
                                if isMediaOverlay {
                                    mediaOverlayPlayer.toggle(from: controls.mediaOverlayMetadata)
                                } else if speechState == .playing {
                                    controls.speech.pause()
                                } else if speechState == .paused {
                                    controls.speech.resume()
                                } else if speechState == .failed {
                                    panel = .speech
                                }
                            },
                            onOpenSheet: {
                                panel = isMediaOverlay ? .mediaOverlay : .speech
                            }
                        )
                    }
                    .padding(.trailing, 16)
                    .padding(.bottom, 12)
                }
            }

            if trial != nil {
                VStack {
                    Spacer()
                    Button(action: finishTrial) {
                        Label(bookDockText("返回编辑"), systemImage: "arrow.uturn.backward")
                            .font(.subheadline.weight(.semibold))
                            .padding(.horizontal, 16)
                            .frame(minHeight: 44)
                            .contentShape(Capsule())
                    }
                    .buttonStyle(.plain)
                    .foregroundStyle(.primary)
                    .readerGlass(in: Capsule())
                    .padding(.bottom, 18)
                }
            } else if chromeVisible {
                ReaderDeferredView { chromeOverlay }
            }

            if trial == nil, searchNavigatorVisible, let index = selectedSearchResultIndex {
                VStack {
                    Spacer()
                    ReaderSearchNavigationBar(
                        index: index,
                        count: controls.matches.count,
                        navigating: searchNavigationPending,
                        onPrevious: { moveSearchMatch(from: index, by: -1) },
                        onNext: { moveSearchMatch(from: index, by: 1) },
                        onResults: { openContents(.search) },
                        onCollapse: {
                            query = ""
                            invalidateSearch()
                        }
                    )
                }
            }

            if let image = viewingImage {
                ReaderDeferredView {
                    ContentImageLightboxView(
                        image: image.image,
                        imageData: image.data,
                        mimeType: image.mimeType,
                        caption: image.caption,
                        suggestedFileName: image.suggestedFileName(bookTitle: publication.title),
                        sourceRect: image.sourceRect,
                        onToast: { style, message in showToast(message, style: style) },
                        onDismiss: { viewingImage = nil }
                    )
                }
                .id(image.id)
            }

            ReaderToastOverlay(state: toastState, topPadding: chromeVisible ? 58 : 12)
        }
    }

    var readerActivityLifecycle: some View {
        ReaderDeferredView { readingContent }
        .animation(.easeInOut(duration: 0.2), value: chromeVisible)
        .animation(.snappy(duration: 0.2), value: controls.selection != nil)
        .statusBarHidden(!chromeVisible && controls.ready)
        .persistentSystemOverlays(controls.ready && !chromeVisible && failure == nil ? .hidden : .automatic)
        .task { await load() }
        .task(id: nearBookEnd) { await loadCompletionContext() }
        .task(id: records.sessions.count) { await loadReadingWordsPerMinute() }
        .task(id: endOfBookStateKey) { syncEndOfBookState() }
        .onAppear {
            readerVisible = true
            restoreManualTimer()
            ReaderOrientationLock.setPortraitLocked(chromePrefs.portraitLock)
            controls.command("setPrefetchActive", scenePhase == .active)
            ReaderAI.shared.setLocalBookToolExecutor(for: publication.content) { [weak controls] name, arguments, readingScope in
                guard let controls else { throw ReaderServiceError.unavailable }
                return try await controls.aiBookTool(name: name, arguments: arguments, readingScope: readingScope)
            }
            if let server, server.cachedAIStatus == nil {
                Task { _ = try? await server.readerAIStatus() }
            }
            sleepTimer.onExpired = { [weak controls, weak mediaOverlayPlayer] in
                controls?.speech.pause()
                mediaOverlayPlayer?.pause()
            }
            controls.speech.onBeforePlay = { [weak mediaOverlayPlayer] in
                mediaOverlayPlayer?.stop(clearHighlight: true)
            }
            controls.speech.onChapterBoundaryReached = { [weak sleepTimer] in
                sleepTimer?.onChapterBoundaryReached() ?? false
            }
            mediaOverlayPlayer.configure(
                controls: controls,
                serverProvider: { server },
                publicationProvider: { publication },
                onBeforePlay: { [weak controls] in
                    controls?.speech.stop()
                    controls?.stopAutoReading()
                },
                onChapterBoundaryReached: { [weak sleepTimer] in
                    sleepTimer?.onChapterBoundaryReached() ?? false
                }
            )
            controls.onInlineMediaPlaying = { [weak controls, weak mediaOverlayPlayer] in
                controls?.speech.pause()
                mediaOverlayPlayer?.pause()
            }
        }
        .onDisappear {
            sleepTimer.cancel()
            mediaOverlayPlayer.stop(clearHighlight: false)
            syncedPositionTask?.cancel()
            if let server, isRemote { remoteStore?.scheduleProgressFlush(using: server, immediately: true) }
            suspendManualTimer()
            if readerVisible && scenePhase == .active && controls.autoReadingState?.status == .running {
                UIApplication.shared.isIdleTimerDisabled = false
            }
            readerVisible = false
            ReaderAI.shared.setLocalBookToolExecutor(for: publication.content, nil)
            controls.speech.stop()
            controls.command("setPrefetchActive", false)
            pauseAutomatic()
            releaseTimerClaim()
            ReadingTimerFocus.release(timerFocusID)
            ReadingLiveActivityController.shared.endAllImmediately()
            ReaderOrientationLock.setPortraitLocked(false)
        }
        .onReceive(NotificationCenter.default.publisher(for: ReadingLiveActivityNotification.togglePause)) { _ in
            toggleManualTimerPause()
        }
        .onReceive(NotificationCenter.default.publisher(for: ReadingLiveActivityNotification.stopTimer)) { _ in
            if timerStart != nil {
                stopTimer()
            }
        }
        .task(id: automaticTimingEnabled || isRemote || timerStart != nil) {
            guard automaticTimingEnabled || isRemote || timerStart != nil else { return }
            while !Task.isCancelled {
                do { try await Task.sleep(for: .seconds(5)) } catch { break }
                updateAutomaticTimer()
                if timerStart != nil && !timerIsPaused { checkpointManualTimer() }
                renewTimerClaim()
            }
        }
        .onReceive(controls.speech.$state.removeDuplicates()) { state in
            let speaking = state == .playing || state == .preparing
            if speaking && !speechPlaying {
                pauseAutomatic()
                mediaOverlayPlayer.stop(clearHighlight: true)
            }
            speechState = state
        }
        .onChange(of: speechPrefs) { _, preferences in
            ReaderPreferencesStore.saveSpeechPreferences(preferences)
        }
        .onChange(of: autoReadingPrefs) { _, preferences in
            ReaderPreferencesStore.saveAutoReadingPreferences(preferences)
        }
        .onChange(of: readerVisible && scenePhase == .active && controls.autoReadingState?.status == .running) { _, keepAwake in
            UIApplication.shared.isIdleTimerDisabled = keepAwake
        }
        .onChange(of: controls.autoReadingState?.errorMessage) { _, error in
            if let error, panel != .autoReading { showToast(error, style: .warning) }
        }
        .onReceive(controls.readingActivity) { anchor, activity in
            checkpointPosition(anchor, activity: activity)
            if activity == .sync {
                manualStartAnchor = nil
                observeAutomatic(anchor, activity: .passive)
                return
            }
            if automaticTimingEnabled && scenePhase == .active && panel != nil && activity == .jump {
                pendingReadingJump = anchor
            }
            observeAutomatic(anchor, activity: activity)
        }
        .onChange(of: automaticBodyVisible) { _, visible in
            if !visible { pauseAutomatic() }
            else if let pendingReadingJump {
                self.pendingReadingJump = nil
                observeAutomatic(pendingReadingJump, activity: .jump)
            }
        }
    }

    var publicationLifecycle: some View {
        readerActivityLifecycle
        .onChange(of: controls.ready) { _, ready in
            guard ready else { return }
            hasPresentedPublication = true
            reconcileRemotePosition()
            controls.command("setPrefetchActive", scenePhase == .active)
            controls.command("setWordsPerMinute", readingWordsPerMinute)
            controls.applyAppearance(appearance, theme: theme)
            showMarks()
            let revisionAlreadySeen = progress?.progressRevisionId == publication.content.revisionID
                && progress?.contentUpdateUnseen == false
            if isRemote && !publication.usingDownload && !revisionAlreadySeen {
                Task { @MainActor in
                    do { try await connection().acknowledgeReadRevision(publication.content) }
                    catch where BookDockServer.isTransportFailure(error) || error is CancellationError {}
                    catch { readerLog.debug("Background revision ack skipped: \(error.localizedDescription, privacy: .public)") }
                }
            }
        }
        .onChange(of: readingWordsPerMinute) { _, value in
            controls.command("setWordsPerMinute", value)
        }
        .onChange(of: controls.navigationActive) { _, active in
            if !active { reconcileRemotePosition() }
        }
        .onReceive(remoteStore?.$changeCount.dropFirst().eraseToAnyPublisher() ?? Empty().eraseToAnyPublisher()) { _ in
            if initialized && isRemote { try? loadRemoteSnapshot() }
        }
        .onChange(of: appearance) { _, value in
            controls.applyAppearance(value, theme: trialTheme ?? theme)
        }
        .onChange(of: theme) { _, value in
            syncChineseConversionFromTheme(value)
            controls.applyAppearance(appearance, theme: trialTheme ?? value)
        }
        .onChange(of: resourceOrderReceipts) { previous, latest in
            guard let server, let account = server.account,
                  let cached = server.cachedReaderTheme(account: account) else { return }
            var current = theme ?? cached
            if previous[0] != latest[0] { current.accountFontOrder = cached.accountFontOrder }
            if previous.dropFirst() != latest.dropFirst() { current.customThemes = cached.customThemes }
            theme = current
        }
        .task(id: "\(controls.ready)-\(controls.sectionLoading)-\(controls.jumping)") {
            guard controls.ready && (controls.sectionLoading || controls.jumping) else {
                withAnimation(.easeOut(duration: 0.15)) {
                    showLoadingIndicator = false
                }
                return
            }
            showLoadingIndicator = false
            try? await Task.sleep(for: .milliseconds(controls.jumping ? 120 : 250))
            if !Task.isCancelled && controls.ready && (controls.sectionLoading || controls.jumping) {
                withAnimation(.easeIn(duration: 0.15)) {
                    showLoadingIndicator = true
                }
            }
        }
        .onChange(of: controls.position?.cfi) { _, newValue in
            if newValue != nil && showNavigationRetry {
                showNavigationRetry = false
            }
        }
    }

    var readerLifecycle: some View {
        publicationLifecycle
        .onChange(of: controls.activeIdeaHit?.token) { _, _ in
            guard let event = controls.activeIdeaHit else {
                if queuedPopoverAction != nil {
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) {
                        runQueuedPopoverActionIfNeeded()
                    }
                }
                return
            }
            let resolved = resolvedIdeaPopoverItems(for: event)
            if resolved.count >= 4 {
                controls.dismissIdeaPopover()
                viewingIdeaList = IdeaListPresentation(items: resolved)
            }
        }
        .onChange(of: controls.position?.cfi) { _, _ in
            if controls.activeIdeaHit != nil {
                controls.dismissIdeaPopover()
            }
        }
        .onChange(of: theme?.showFriendIdeas ?? true) { _, enabled in
            if !enabled, controls.activeIdeaHit?.ideas.allSatisfy(\.isFriend) == true {
                controls.dismissIdeaPopover()
            }
            showMarks()
        }
        .task(id: "\(publication.content.positionKey):\(publication.ideaLibraryID ?? ""):\(publication.ideaListingID ?? "")") {
            await refreshRemoteIdeas()
        }
        .onChange(of: controls.ready) { _, ready in
            if !ready {
                selectedSearchMatchID = nil
                searchResultScrollPosition = nil
                searchNavigatorVisible = false
                lastSubmittedQuery = ""
                chapterScrollPosition = nil
                collapsedChapters = []
            }
        }
        .onChange(of: searchHighlightsVisible) { _, visible in
            controls.command("setSearchHighlightsVisible", visible)
        }
        .onChange(of: reduceMotion) { _, value in
            appearance.reduceMotion = value
        }
        .onChange(of: colorScheme) { _, newScheme in
            guard scenePhase != .background else { return }
            appearance.systemDark = (systemColorScheme ?? newScheme) == .dark
        }
        .onChange(of: systemColorScheme) { _, newScheme in
            guard scenePhase != .background else { return }
            appearance.systemDark = (newScheme ?? colorScheme) == .dark
        }
    }

    var readerForegroundLifecycle: some View {
        readerLifecycle
        .onChange(of: chromePrefs.portraitLock) { _, locked in
            if readerVisible {
                ReaderOrientationLock.setPortraitLocked(locked)
            }
        }
        .onChange(of: scenePhase) { _, phase in
            controls.command("setPrefetchActive", phase == .active)
            if phase != .background {
                appearance.systemDark = effectiveSystemDark
            }
            if phase == .active, readerVisible {
                ReaderOrientationLock.setPortraitLocked(chromePrefs.portraitLock)
            }
            if phase != .active { pendingReadingJump = nil }
            if phase == .background, let server, isRemote {
                remoteStore?.scheduleProgressFlush(using: server, immediately: true)
            }
            if phase == .active, readerVisible {
                restoreManualTimer()
            } else if phase != .active, timerStart != nil {
                if ReadingLiveActivityController.shared.isActive { checkpointManualTimer() }
                else { suspendManualTimer() }
            }
        }
        .task(id: initialized && scenePhase == .active ? readingConnectionGeneration : nil) {
            if initialized && scenePhase == .active { await refreshRemotePosition() }
        }
    }

    var readerPrimarySheets: some View {
        ReaderDeferredView { readerForegroundLifecycle }
        .fullScreenCover(item: $mediaPlayback) { playback in
            ReaderVideoPlayer(player: playback.player)
        }
        .onChange(of: server?.account) {
            deletion = nil
            aiChatStore = nil
            if trial != nil { finishTrial() }
            resumeTrial = nil
            if panel == .trialEditor { panel = nil }
        }
        .sheet(item: $panel, onDismiss: {
            panelDidDismiss()
        }) { presented in
            panelView(presented)
                .preferredColorScheme(systemColorScheme)
        }
        .sheet(item: $draft, onDismiss: {
            if let queued = queuedIdeaHit {
                queuedIdeaHit = nil
                guard readerVisible, draft == nil, viewingIdea == nil, viewingIdeaList == nil else { return }
                DispatchQueue.main.async {
                    controls.activeIdeaHit = queued
                }
            }
        }) { activeDraft in
            ReaderIdeaComposerSheet(
                initialText: activeDraft.text,
                isNote: activeDraft.existing == nil || activeDraft.existing?.type == .note,
                isRemote: isRemote,
                initialImages: activeDraft.existing?.images ?? [],
                initialVisibility: activeDraft.existing?.visibility,
                commands: annotationCommands,
                server: server,
                onSave: { text, images, visibility in
                    let revision = publication.content.revisionID
                    var savedHit: ReaderControls.AnnotationHit?
                    var savedChapter: String?
                    if let mark = activeDraft.existing {
                        try editMark(mark, text: text, images: images, visibility: visibility)
                        if mark.type == .note, let rect = activeDraft.popoverRect,
                           let cfi = mark.navigation(in: revision) ?? activeDraft.anchor?.cfi {
                            savedHit = ReaderControls.AnnotationHit(
                                id: mark.id,
                                cfi: cfi,
                                text: mark.text,
                                rect: rect,
                                spineHref: activeDraft.anchor?.spineHref,
                                textOffset: activeDraft.anchor?.textOffset,
                                isFriend: false
                            )
                            savedChapter = mark.chapter ?? activeDraft.anchor?.chapter
                        }
                    } else if let anchor = activeDraft.anchor {
                        let newID = try addMark(.note, at: anchor, note: text, images: images, visibility: visibility)
                        if let rect = activeDraft.popoverRect {
                            savedHit = ReaderControls.AnnotationHit(
                                id: newID,
                                cfi: anchor.cfi,
                                text: anchor.text ?? "",
                                rect: rect,
                                spineHref: anchor.spineHref,
                                textOffset: anchor.textOffset,
                                isFriend: false
                            )
                            savedChapter = anchor.chapter
                        }
                    }
                    if let savedHit {
                        queuedIdeaHit = ReaderControls.IdeaHitEvent(
                            ideas: [savedHit],
                            highlights: activeDraft.overlappingHighlights,
                            chapter: savedChapter
                        )
                    }
                    self.draft = nil
                },
                onCancel: {
                    queuedIdeaHit = nil
                    self.draft = nil
                }
            )
        }
        .sheet(item: $viewingIdeaList) { presentation in
            ReaderIdeaListSheet(
                items: presentation.items,
                commands: annotationCommands,
                server: server,
                onSelectDetail: { item in
                    viewingIdeaList = nil
                    Task { @MainActor in
                        try? await Task.sleep(for: .milliseconds(220))
                        viewingIdea = item
                    }
                },
                onWriteOwnIdea: { anchor in
                    viewingIdeaList = nil
                    let revision = publication.content.revisionID
                    let nextDraft: MarkDraft
                    if let existing = records.marks.first(where: {
                        $0.type == .note && $0.navigation(in: revision) == anchor.cfi
                    }) {
                        nextDraft = MarkDraft(anchor: anchor, existing: existing, text: existing.note ?? "")
                    } else {
                        nextDraft = MarkDraft(anchor: anchor, existing: nil, text: "")
                    }
                    Task { @MainActor in
                        try? await Task.sleep(for: .milliseconds(220))
                        draft = nextDraft
                    }
                },
                onClose: {
                    viewingIdeaList = nil
                }
            )
        }
        .sheet(item: $viewingIdea) { item in
            NavigationStack {
                DiscussionDetailView(
                    target: isRemote ? .idea(id: item.mark.id, revisionID: publication.content.revisionID) : .localIdea(item.mark),
                    model: model,
                    server: isRemote ? server : nil,
                    annotationCommands: annotationCommands,
                    onBeforeNavigateAway: {
                        viewingIdea = nil
                    },
                    onEditIdea: item.own ? {
                        viewingIdea = nil
                        draft = MarkDraft(anchor: nil, existing: item.mark, text: item.mark.note ?? "")
                    } : nil,
                    onShareIdea: {
                        let identity = item.own
                            ? shareAuthor
                            : ShareAuthorIdentity.current(
                                displayName: item.authorName ?? "",
                                avatarKey: item.authorAvatarKey,
                                localAvatarImage: nil
                            )
                        viewingIdea = nil
                        shareDraft = ShareDraft(source: ReaderShareSource(
                            title: publication.title,
                            author: publication.author,
                            chapter: item.mark.chapter,
                            excerpt: item.mark.text,
                            note: item.mark.note,
                            identity: identity,
                            createdAt: item.mark.createdAt
                        ))
                    },
                    onDeleteIdea: item.own ? {
                        viewingIdea = nil
                        requestDelete(item.mark)
                    } : nil
                )
                .toolbar {
                    ToolbarItem(placement: .topBarLeading) {
                        Button {
                            viewingIdea = nil
                        } label: {
                            Image(systemName: "xmark")
                        }
                        .accessibilityLabel(bookDockText("关闭"))
                    }
                }
            }
        }
        .sheet(item: $shareDraft) { item in
            ReaderShareSheet(source: item.source, server: server)
        }
    }

    var body: some View {
        ReaderDeferredView { readerPrimarySheets }
        .alert(
            bookDockText("删除想法？"),
            isPresented: Binding(
                get: { deletingIdeaConfirmation != nil },
                set: { if !$0 { deletingIdeaConfirmation = nil } }
            )
        ) {
            Button(bookDockText("删除"), role: .destructive) {
                if let mark = deletingIdeaConfirmation {
                    deletingIdeaConfirmation = nil
                    delete(mark)
                }
            }
            Button(bookDockText("取消"), role: .cancel) {
                deletingIdeaConfirmation = nil
            }
        } message: {
            Text(bookDockText("删除后将同时移除相关图片与讨论，且无法撤销。"))
        }
        .sheet(item: $selectionReplacementDraft) { item in
            ReplacementRuleEditorSheet(
                initial: nil,
                bookID: publication.content.bookKey,
                selection: item.selection,
                existingGroups: replacementExistingGroups,
                canPublishToInstance: server?.accountInfo?.role == "owner",
                onDismiss: { selectionReplacementDraft = nil },
                onSave: { draft in
                    try await saveReplacementDraft(draft, selection: item.selection)
                }
            )
        }
        .sheet(item: $dictionaryDraft, onDismiss: {
            controls.clearSelection()
        }) { item in
            ReaderDictionarySheet(selection: item.selection.text ?? "", server: server)
                .id(item.id)
        }
        .onChange(of: publication.id) {
            dictionaryDraft = nil
            aiChatStore = nil
        }
        .onChange(of: server.map(ObjectIdentifier.init)) { dictionaryDraft = nil }
        .sheet(item: $translationDraft, onDismiss: {
            controls.clearSelection()
        }) { item in
            ReaderTranslationSheet(
                selection: item.selection,
                content: publication.content,
                server: server
            )
        }
        .task(id: server.map(ObjectIdentifier.init), priority: .utility) {
            guard let server, let account = server.account else { return }
            async let aiStatus: Void = { _ = try? await server.readerAIStatus(force: false) }()
            async let translationPrefs: Void = { _ = try? await server.translationPreferences() }()
            async let speechSync: Void = {
                if let services = try? await server.speechServices(force: false) {
                    await DeviceTTSStore.shared.syncPersonalServices(services: services, account: account, server: server)
                }
            }()
            _ = await (aiStatus, translationPrefs, speechSync)
        }
        .sheet(isPresented: Binding(
            get: { pendingTime != nil && panel != .notes && panel != .data && !busy },
            set: { presented in
                if !presented && !busy {
                    pendingTime = nil
                    finishAfterSavingTime = false
                }
            }
        )) {
            if let time = pendingTime {
                ArchiveTimeFormSheet(
                    manualSession: time,
                    onSave: { adjusted in
                        saveTime(adjusted)
                    },
                    onDiscard: {
                        clearManualTimer()
                        pendingTime = nil
                        finishAfterSavingTime = false
                    }
                )
            }
        }
        .sheet(item: $endReviewEditor) { item in
            BookReviewEditorSheet(mode: item.mode) {
                await loadCompletionContext(force: true)
            }
        }
        .alert(bookDockText("无法读取此章节，请重试。"), isPresented: $navigationFailed) {
            Button(bookDockText("重试")) {
                showNavigationRetry = false
                controls.command("retryNavigation", "")
            }
            Button(bookDockText("取消"), role: .cancel) {}
        }
        .background(keyboardPageTurnShortcuts)
    }

    @ViewBuilder
    private var keyboardPageTurnShortcuts: some View {
        if canUseKeyboardPageTurn {
            VStack(spacing: 0) {
                Button("") { controls.turnPage(.previous) }
                    .keyboardShortcut(.leftArrow, modifiers: [])
                Button("") { controls.turnPage(.next) }
                    .keyboardShortcut(.rightArrow, modifiers: [])
                Button("") { controls.turnPage(.previous) }
                    .keyboardShortcut(.upArrow, modifiers: [])
                Button("") { controls.turnPage(.next) }
                    .keyboardShortcut(.downArrow, modifiers: [])
                Button("") { controls.turnPage(.next) }
                    .keyboardShortcut(.space, modifiers: [])
            }
            .opacity(0)
            .allowsHitTesting(false)
            .accessibilityHidden(true)
        }
    }

    private var canUseKeyboardPageTurn: Bool {
        controls.ready
            && panel == nil
            && draft == nil
            && viewingIdea == nil
            && viewingIdeaList == nil
            && dictionaryDraft == nil
            && translationDraft == nil
            && shareDraft == nil
            && selectionReplacementDraft == nil
            && endReviewEditor == nil
            && pendingTime == nil
            && mediaPlayback == nil
            && viewingImage == nil
    }

    @ViewBuilder
    var chromeOverlay: some View {
        VStack(spacing: 10) {
            ReaderTopBar(
                busy: busy,
                timerRunning: timerStart != nil,
                timerLocked: pendingTime != nil,
                canBookmark: controls.ready && controls.bookmarkState?.canToggle == true,
                bookmarkActive: bookmarkActive,
                autoReadingStatus: controls.autoReadingState?.status ?? .idle,
                canAutoRead: controls.ready && !controls.atBookEnd,
                speechState: speechState,
                actionOrder: chromePrefs.topRightOrder,
                onClose: close,
                onBookmark: toggleBookmark,
                onToggleTimer: {
                    if timerStart != nil {
                        stopTimer()
                    } else {
                        startTimer()
                    }
                },
                onAutoReading: toggleAutoReadingFromMenu,
                onSpeech: toggleSpeechFromMenu
            )
            .transition(.move(edge: .top).combined(with: .opacity))

            Spacer()

            HStack(spacing: 8) {
                if !searchNavigatorVisible && (controls.canGoBack || controls.canGoForward) {
                    ReaderHistoryPill(
                        canGoBack: controls.canGoBack,
                        canGoForward: controls.canGoForward,
                        busy: busy,
                        onGoBack: { controls.goBack() },
                        onGoForward: { controls.goForward() }
                    )
                }
                Spacer(minLength: 0)
                if let autoState = controls.autoReadingState,
                   autoState.status == .running || autoState.status == .paused {
                    ReaderAutoReadingPill(
                        state: autoState,
                        onTogglePause: performAutoReadingAction,
                        onOpenSettings: { panel = .autoReading },
                        onStop: { controls.stopAutoReading() }
                    )
                } else if speechState != .idle {
                    ReaderSpeechPill(
                        state: speechState,
                        sleepTimer: sleepTimer,
                        onTogglePause: {
                            if speechState == .playing {
                                controls.speech.pause()
                            } else if speechState == .paused {
                                controls.speech.resume()
                            } else if speechState == .failed {
                                panel = .speech
                            }
                        },
                        onOpenSettings: { panel = .speech },
                        onStop: { controls.speech.stop() }
                    )
                } else if mediaOverlayPlayer.isActive {
                    ReaderMediaOverlayPill(
                        player: mediaOverlayPlayer,
                        sleepTimer: sleepTimer,
                        onTogglePause: { mediaOverlayPlayer.toggle(from: controls.mediaOverlayMetadata) },
                        onOpenSettings: { panel = .mediaOverlay },
                        onStop: { mediaOverlayPlayer.stop() }
                    )
                } else if controls.ready && controls.mediaOverlayMetadata.available {
                    Button {
                        mediaOverlayPlayer.start(from: controls.mediaOverlayMetadata)
                    } label: {
                        Image(systemName: "headphones")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.primary)
                            .frame(width: 40, height: 40)
                            .readerGlass(in: Circle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(controls.mediaOverlayMetadata.label.isEmpty ? bookDockText("随书音频") : controls.mediaOverlayMetadata.label)
                }
                if chromePrefs.showTimerPill || timerStart != nil {
                    ReaderTimerPill(
                        timerRunning: timerStart != nil,
                        timerPaused: timerIsPaused,
                        timerStart: timerStart,
                        pausedElapsedSeconds: Int(timerAccumulatedSeconds),
                        busy: busy,
                        onStartTimer: startTimer,
                        onTogglePause: toggleManualTimerPause,
                        onStopTimer: stopTimer
                    )
                }
            }
            .padding(.horizontal, 16)

            if searchNavigatorVisible {
                Color.clear.frame(height: 50)
            } else {
                ReaderBottomBar(
                    canOpenContents: controls.ready,
                    hiddenTabs: chromePrefs.hiddenBottomTabs,
                    onContents: { openContents(.contents) },
                    onNotes: { panel = .notes },
                    onData: { panel = .data },
                    onAppearance: { panel = .appearance },
                    onAI: {
                        aiSelection = nil
                        _ = preparedAIChatStore(selection: nil)
                        panel = .ai
                    }
                )
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }
        }
    }

    var notesPanelView: some View {
        ReaderNotesSheet(
            bookTitle: publication.title,
            records: records,
            revisionID: publication.content.revisionID,
            busy: busy,
            chapters: controls.chapters,
            content: publication.content,
            annotationCommands: annotationCommands,
            model: model,
            server: server,
            onJump: { cfi in controls.command("chapter", cfi) },
            onEditMark: { mark in
                queuedDraft = MarkDraft(
                    anchor: nil,
                    existing: mark,
                    text: mark.type == .note ? mark.note ?? "" : (mark.bookmarkText.title ?? "")
                )
                panel = nil
            },
            onRenameBookmark: { mark, name in
                try editMark(mark, text: name)
            },
            onDeleteMark: requestDelete,
            onShareMark: { mark in
                guard mark.type != .bookmark else { return }
                queuedShareDraft = ShareDraft(source: ReaderShareSource(
                    title: publication.title,
                    author: publication.author,
                    mark: mark,
                    identity: shareAuthor
                ))
                panel = nil
            }
        )
    }

    var dataPanelView: some View {
        ReaderDataSheet(
            records: records,
            revisionID: publication.content.revisionID,
            fraction: controls.position?.fraction,
            busy: busy,
            content: publication.content,
            initialOverview: bookOverview,
            initialLedger: completionLedger,
            server: server,
            onOverviewUpdated: { overview in
                bookOverview = overview
                completionLedger = overview.ledger
                readingWordsPerMinute = overview.stats.wordsPerMinute
            },
            onDataMutated: {
                if !isRemote, let reloaded = try? deviceRecords.load() {
                    records = reloaded
                }
            }
        )
    }

    var appearanceSnapshot: ReaderAppearanceSnapshot {
        let scope = ReaderTheme.scope(for: server?.account)
        let pending = ReadingOrderSync.shared.pending[ReadingOrderSync.key(scope, "fonts")]
        let synced = pending ?? theme?.accountFontOrder ?? []
        return ReaderAppearanceSnapshot(
            values: controls.layout?.values ?? [:],
            fallbackAppearance: appearance,
            fallbackShowHeaderFooter: showHeaderFooter,
            availableFonts: (theme?.availableFonts ?? []) + (theme?.availableFontNames?.keys.filter {
                theme?.fontPreferences?[$0]?.enabled == false && theme?.availableFonts.contains($0) != true
            } ?? []),
            availableFontNames: theme?.availableFontNames ?? [:],
            fontAliases: theme?.fontAliases ?? [:],
            fontOrder: localFontOrder,
            accountFontOrder: synced,
            preferences: theme?.fontPreferences,
            instanceFontIDs: theme?.instanceFontIDs ?? [],
            deletableAccountFontIDs: server?.accountInfo?.role == "owner"
                ? Set(theme?.availableFonts ?? [])
                : theme?.ownedAccountFontIDs ?? [],
            isTXT: publication.format == "txt",
            chineseConversion: controls.chineseConversion
        )
    }

    var resourceOrderReceipts: [Int] {
        let scope = ReaderTheme.scope(for: server?.account)
        return ["fonts", "themes", "palettes", "css", "highlights"].map {
            ReadingOrderSync.shared.receipts[ReadingOrderSync.key(scope, $0)] ?? 0
        }
    }

    @ViewBuilder
    func panelView(_ presented: Panel) -> some View {
        switch presented {
        case .contents:
            ReaderContentsSheet(
                bookTitle: publication.title,
                bookFormat: publication.format,
                coverBook: contentsCoverBook,
                server: server,
                progressFraction: controls.position?.fraction,
                chapters: controls.chapters,
                currentChapter: controls.position?.chapter,
                currentChapterHref: controls.currentChapterHref,
                collapsedChapters: $collapsedChapters,
                chapterScrollPosition: $chapterScrollPosition,
                chapterScrollOffset: $chapterScrollOffset,
                lastPositionedChapterIndex: $lastPositionedChapterIndex,
                reversedOrder: $tocReversedOrder,
                tab: $contentsTab,
                searchResultScrollPosition: $searchResultScrollPosition,
                searchResultScrollOffset: $searchResultScrollOffset,
                query: $query,
                lastSubmittedQuery: lastSubmittedQuery,
                matches: controls.matches,
                searching: controls.searching,
                searchProgress: controls.searchProgress,
                searchFailed: controls.searchFailed,
                searchTruncated: controls.searchTruncated,
                selectedMatchID: selectedSearchMatchID,
                searchHistory: controls.searchHistory,
                onClearSearchHistory: {
                    controls.searchHistory = []
                    UserDefaults.standard.removeObject(forKey: publication.searchHistoryKey)
                    controls.command("clearSearchHistory", "")
                },
                onDeleteSearchHistoryItem: { term in
                    let updated = controls.searchHistory.filter { $0 != term }
                    controls.searchHistory = updated
                    if updated.isEmpty {
                        UserDefaults.standard.removeObject(forKey: publication.searchHistoryKey)
                    } else {
                        UserDefaults.standard.set(updated, forKey: publication.searchHistoryKey)
                    }
                    controls.command("setSearchHistory", updated)
                },
                onInvalidateSearch: invalidateSearch,
                onSearch: search,
                onSelectChapter: { chapter in
                    searchNavigatorVisible = false
                    controls.navigate("chapter", chapter: chapter)
                },
                onSelectMatch: { selectSearchMatch($0, opensNavigator: true) }
            )
        case .appearance:
            let resourceAccount = server?.account
            ReaderAppearanceSheet(
                snapshot: appearanceSnapshot,
                bookOverrideGroups: bookOverrideGroups,
                horizontalPaddingLimit: controls.horizontalPaddingLimit,
                presets: theme?.availablePresets ?? [],
                activePresetID: theme?.activePresetId,
                onUpdateFields: { fields, group in
                    updateReaderFields(fields, group: group.rawValue)
                },
                onSelectTheme: { id in
                    selectReadingTheme(id)
                },
                onSelectPalette: { id in
                    applyThemePatch(kind: "palette", id: id)
                },
                onSetCss: { mode, id in
                    applyThemePatch(kind: "css", id: id, mode: mode.rawValue)
                },
                onToggleHighlight: { id in
                    applyThemePatch(kind: "highlight", id: id)
                },
                onSetThemeMode: { mode in
                    setReadingThemeMode(mode.rawValue)
                },
                onSelectPreset: activatePreset,
                onSavePreset: savePreset,
                onDeletePreset: deletePreset,
                onToggleBookOverrideGroup: setBookOverrideGroup,
                onResetAllBookOverrides: resetAllBookOverrides,
                canManageServerResources: server?.account != nil,
                canUploadServerResources: server?.account != nil && allowsServerResourceUpload,
                deviceThemesRaw: theme?.deviceThemes,
                accountThemesRaw: theme?.customThemes,
                ownedInstanceThemes: server?.accountInfo?.role == "owner" ? try? ReadingResources.instanceThemeLibrary(theme?.instanceThemes) : nil,
                themeCopy: themeCopy,
                onImportDeviceFont: importDeviceFont,
                onUploadDeviceFont: uploadDeviceFont,
                onRetryFont: { controls.applyAppearance(appearance, theme: theme) },
                onDeleteFont: { items in
                    guard server?.account == resourceAccount else { throw ServerError.status(403) }
                    return try await deleteFonts(items)
                },
                onFontPreference: { id, name, enabled, scope in
                    guard let server, let resourceAccount, server.account == resourceAccount else { throw CancellationError() }
                    defer { applyCachedFontPreferences(from: server, account: resourceAccount) }
                    try await server.updateFontPreference(id, name: name, enabled: enabled, availability: scope, account: resourceAccount)
                },
                onDeviceFontVisibilityChange: {
                    theme = (theme ?? ReaderTheme()).withDeviceSettings(for: publication.content, account: server?.account)
                },
                onReorderThemes: { kind, ids in
                    guard let server, let resourceAccount else { throw ServerError.status(401) }
                    try await server.updateThemeOrder(kind, ids: ids, account: resourceAccount)
                },
                onReorderFonts: { ids in
                    guard let server, let resourceAccount else { throw ServerError.status(401) }
                    try await server.updateReaderFontOrder(ids, account: resourceAccount)
                },
                onSaveDeviceFontOrder: { ids in
                    ReaderTheme.saveFontOrder(ids)
                    localFontOrder = ReaderTheme.deviceFontOrder
                },
                onExportFont: { items in
                    guard server?.account == resourceAccount else { throw ServerError.status(403) }
                    return try await exportFonts(items)
                },
                onImportThemePackage: importThemePackage,
                onExportThemePackage: { items in
                    guard server?.account == resourceAccount else { throw ServerError.status(403) }
                    return try await exportThemePackage(items)
                },
                orderScope: ReaderTheme.scope(for: server?.account),
                saveDefinition: saveThemeDefinition,
                imageData: loadThemeImage,
                onSavePalette: savePalette,
                onSaveCssCard: saveCssCard,
                undoDeletion: deletion == nil ? nil : undoThemeDeletion,
                onResetBuiltin: resetBuiltin,
                onDeleteThemeCards: { items in
                    guard server?.account == resourceAccount else { throw ServerError.status(403) }
                    return try await deleteThemeCards(items)
                },
                replacements: ReaderBookReplacementsContext(
                    bookID: publication.content.bookKey,
                    rules: currentReplacementRules,
                    chapters: controls.chapters,
                    matchCounts: replacementCounts,
                    readerReady: controls.ready,
                    canEditBookRules: !isRemote || server?.account != nil,
                    canPublishToInstance: server?.accountInfo?.role == "owner",
                    onToggleOverride: { rule, enabled in
                        try await setReplacementOverride(id: rule.id, enabled: enabled)
                    },
                    onToggleBookRule: { rule, enabled in
                        try await toggleBookReplacementRule(rule, enabled: enabled)
                    },
                    onSaveRule: { draft in
                        try await saveReplacementDraft(draft, selection: nil)
                    },
                    onDeleteRule: { rule in
                        try await deleteBookReplacementRule(rule)
                    },
                    onJumpToPoint: { href, textOffset, replacement in
                        controls.jumpToReplacement(href: href, textOffset: textOffset, replacement: replacement)
                    },
                    onAppearLoadCounts: {
                        await loadReplacementMatchCounts()
                    }
                ),
                onChromePreferencesChanged: { next in
                    chromePrefs = next
                },
                automaticTimingEnabled: automaticTimingEnabled,
                onAutomaticTimingChanged: onAutomaticTimingChanged
            )
            .environment(\.startReaderTrial, startTrial)
            .environment(\.canPublishReaderResources, server?.accountInfo?.role == "owner")
            .id(ReaderTheme.scope(for: resourceAccount))
        case .trialEditor:
            if let resumeTrial {
                trialEditor(resumeTrial)
                    .environment(\.startReaderTrial, { request in
                        var request = request
                        if let parent = resumeTrial.parent {
                            request.parent = parent
                            request.saved = resumeTrial.saved
                        }
                        try startTrial(request)
                    })
                    .environment(\.canPublishReaderResources, server?.accountInfo?.role == "owner")
                    .tint(.primary)
                    .presentationDetents([.large])
                    .presentationDragIndicator(.visible)
                    .id(resumeTrial.id)
            }
        case .notes:
            notesPanelView
        case .data:
            dataPanelView
        case .autoReading:
            ReaderAutoReadingSheet(
                isScrolling: resolvedScrolling,
                state: controls.autoReadingState,
                preferences: $autoReadingPrefs,
                onStart: beginAutoReading,
                onPause: {
                    controls.pauseAutoReading()
                },
                onResume: beginAutoReading,
                onStop: {
                    controls.stopAutoReading()
                },
                onConfigure: { mode, speed in
                    guard let status = controls.autoReadingState?.status,
                          status == .running || status == .paused else { return }
                    controls.configureAutoReading(mode: mode, speed: speed)
                }
            )
        case .speech:
            ReaderSpeechSheet(
                state: speechState,
                errorMessage: controls.speech.error?.localizedDescription,
                server: server,
                preferences: $speechPrefs,
                sleepTimer: sleepTimer,
                onStart: beginSpeech,
                onPause: {
                    controls.speech.pause()
                },
                onResume: {
                    controls.speech.resume()
                    panel = nil
                    chromeVisible = false
                },
                onStop: {
                    controls.speech.stop()
                },
                onPrevChapter: {
                    controls.speech.skipPreviousChapter()
                },
                onNextChapter: {
                    controls.speech.skipNextChapter()
                },
                onRecenter: {
                    controls.speech.recenter()
                    panel = nil
                    chromeVisible = false
                },
                onReadFromHere: {
                    controls.speech.restartFromCurrentPage()
                    panel = nil
                    chromeVisible = false
                },
                onConfigure: {
                    reconfigureSpeechIfActive()
                }
            )
        case .mediaOverlay:
            ReaderMediaOverlaySheet(
                player: mediaOverlayPlayer,
                sleepTimer: sleepTimer,
                metadata: controls.mediaOverlayMetadata
            )
        case .ai:
            ReaderAIChatSheet(
                store: aiChatStore ?? ReaderAIChatStore(
                    content: publication.content,
                    server: server,
                    initialSelection: aiSelection
                ),
                initialSelection: aiSelection,
                chapters: controls.chapters,
                currentChapterIndex: controls.chapters.firstIndex {
                    if let href = controls.position?.spineHref, !href.isEmpty {
                        return $0.href == href || $0.href.hasPrefix(href + "#")
                    }
                    return $0.title == controls.position?.chapter
                },
                onJumpToCitation: jumpToAICitation,
                onSaveAsIdea: saveAIMessageAsIdea,
                onSend: sendAIMessage
            )
        }
    }
}

/// Breaks up deeply nested `some View` modifier chains inside `ReadingScreen` into separate
/// SwiftUI view boundaries so Debug builds (`-Onone`) do not accumulate all intermediate
/// `ModifiedContent` return values on the 1 MB main-thread stack in one call chain.
private struct ReaderDeferredView<Content: View>: View {
    @ViewBuilder let content: () -> Content

    var body: some View {
        content()
    }
}
