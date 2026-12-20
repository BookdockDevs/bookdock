import AVKit
import Combine
import OSLog
import SwiftUI
import UniformTypeIdentifiers

struct ReadingCompletionSummary {
    let status: ReaderReadStatus
    let durationSeconds: Int
    let readingDays: Int
    let annotationCount: Int
    let firstReadingDate: String?
    let hasCompleteStatistics: Bool
}

private struct ReaderEndOfBookState: Encodable {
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
    let server: BookDockServer?
    let remoteStore: RemoteReadingStore?
    var shareAuthor: ShareAuthorIdentity = .fallback
    var systemColorScheme: ColorScheme? = nil
    var automaticTimingEnabled = true
    var initiallyShowingLoadingIndicator = false
    let onClose: () -> Void

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.undoManager) private var undoManager
    @StateObject private var controls = ReaderControls()
    @State private var initialized = false
    @State private var showLoadingIndicator = false
    @State private var failure: String?
    @State private var toast: ToastMessage?
    @State private var toastTask: Task<Void, Never>?
    @State private var navigationFailed = false
    @State private var panel: Panel?
    @State private var chromeVisible = false
    @State private var records = ReaderDeviceRecords()
    @State private var progress: ReaderProgress?
    @State private var pendingPosition: String?
    @State private var lastRecordedAnchor: ReaderAnchor?
    @State private var appearance = ReaderAppearance()
    @State private var showHeaderFooter = ReaderPreferencesStore.loadShowHeaderFooter()
    @State private var theme: ReaderTheme?
    @State private var localFontOrder: [String] = ReaderTheme.deviceFontOrder
    @State private var deletion: ReaderThemeDeletion?
    @State private var trial: ReaderTrial?
    @State private var resumeTrial: ReaderTrial?
    @State private var awaitingTrialPanelDismissal = false
    @State private var trialTheme: ReaderTheme?
    @State private var trialAccount: ServerAccount?
    @State private var presetWrite: Task<Void, Never>?
    @State private var presetWriteVersion = 0
    @State private var query = ""
    @State private var lastSubmittedQuery = ""
    @State private var selectedSearchMatchID: String?
    @State private var searchResultScrollPosition: String?
    @State private var searchResultScrollOffset: CGFloat?
    @State private var searchNavigatorVisible = false
    @State private var searchNavigationPending = false
    @State private var contentsTab: ReaderContentsSheet.Tab = .contents
    @State private var collapsedChapters: Set<Int> = []
    @State private var chapterScrollPosition: Int?
    @State private var chapterScrollOffset: CGFloat?
    @State private var lastPositionedChapterIndex: Int?
    @State private var tocReversedOrder = false
    @State private var busy = false
    @State private var draft: MarkDraft?
    @State private var viewingIdea: ReaderIdeaPopoverItem?
    @State private var viewingIdeaList: IdeaListPresentation?
    @State private var queuedIdeaHit: ReaderControls.IdeaHitEvent?
    @State private var queuedPopoverAction: PopoverFollowUp?
    @State private var remoteIdeas: [ReaderIdea] = []
    @State private var queuedDraft: MarkDraft?
    @State private var timerStart: Date?
    @State private var timerUptime: TimeInterval?
    @State private var manualStartAnchor: ReaderAnchor?
    @State private var replacementRules: [ReaderReplacementRule]?
    @State private var replacementVersion = 0
    @State private var replacementCounts: [String: Int] = [:]
    @State private var replacementCountsKey: String?
    @State private var recoveredContentProcess = false
    @State private var speechState: ReaderSpeech.State = .idle
    @State private var pendingTime: ReaderTime?
    @State private var timeZone = TimeZone.current
    @State private var automaticTimer = AutomaticReadingTimer()
    @State private var readerVisible = false
    @State private var mediaPlayback: MediaPlayback?
    @State private var timerClaimAt: Int?
    @State private var lastClaimRequestAt = 0
    @State private var leaseGeneration = 0
    @State private var timerFocusID = UUID()
    @State private var pendingReadingJump: ReaderAnchor?
    @State private var completionLedger: BookDockServer.ReadingBookOverview.Ledger?
    @State private var completionFinishedBooksCount: Int?
    @State private var completionReviewContext: InstanceReviewContext?
    @State private var completionDeviceReview: DeviceBookReview?
    @State private var endReviewEditor: EndReviewEditorPresentation?
    @State private var bookOverview: BookDockServer.ReadingBookOverview?
    @State private var completionRequest = UUID()
    @State private var readingWordsPerMinute: Double?
    @State private var finishAfterSavingTime = false
    @State private var autoReadingPrefs = ReaderPreferencesStore.loadAutoReadingPreferences()
    @State private var speechPrefs = ReaderPreferencesStore.loadSpeechPreferences()

    private let timerLog = Logger(subsystem: "BookDock", category: "ReadingTimer")
    private let readerLog = Logger(subsystem: "BookDock", category: "Reader")

    private var speechPlaying: Bool { speechState == .playing || speechState == .preparing }

    private var selectedSearchResultIndex: Int? {
        guard let selectedSearchMatchID else { return nil }
        return controls.matches.firstIndex { $0.id == selectedSearchMatchID }
    }

    private var searchHighlightsVisible: Bool {
        guard controls.ready else { return false }
        if panel == .contents { return contentsTab == .search }
        return searchNavigatorVisible
    }

    private enum Panel: String, Identifiable {
        case contents, appearance, trialEditor, notes, data, autoReading, speech, ai
        var id: String { rawValue }
    }

    private struct EndReviewEditorPresentation: Identifiable {
        let id = UUID()
        let mode: BookReviewEditorSheet.Mode
    }

    private struct IdeaListPresentation: Identifiable {
        let id = UUID()
        let items: [ReaderIdeaPopoverItem]
    }

    private enum PopoverFollowUp {
        case draft(MarkDraft)
        case share(ShareDraft)
        case delete(ReaderMark)
        case detail(ReaderIdeaPopoverItem)
        case list([ReaderIdeaPopoverItem])
    }

    private struct MarkDraft: Identifiable {
        let id = UUID()
        let anchor: ReaderAnchor?
        let existing: ReaderMark?
        var text: String
        var popoverRect: CGRect? = nil
        var overlappingHighlights: [ReaderControls.AnnotationHit] = []
    }

    private struct MediaPlayback: Identifiable {
        let id = UUID()
        let player: AVPlayer
    }

    private struct SelectionReplacementDraft: Identifiable {
        let id = UUID()
        let selection: ReaderAnchor
    }

    private struct SelectionDraft: Identifiable {
        let id = UUID()
        let selection: ReaderAnchor
    }

    private struct ShareDraft: Identifiable {
        let id = UUID()
        let source: ReaderShareSource
    }

    @State private var selectionReplacementDraft: SelectionReplacementDraft?
    @State private var dictionaryDraft: SelectionDraft?
    @State private var translationDraft: SelectionDraft?
    @State private var shareDraft: ShareDraft?
    @State private var queuedShareDraft: ShareDraft?
    @State private var deletingIdeaConfirmation: ReaderMark?
    @State private var aiSelection: ReaderAnchor?
    @State private var aiChatStore: ReaderAIChatStore?

    private var isRemote: Bool {
        if case .server = publication.content { return true }
        return false
    }

    private var contentsCoverBook: LibraryBookItem? {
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

    private var deviceRecords: DeviceReadingRecords { DeviceReadingRecords(content: publication.content) }
    var annotationCommands: AnnotationCommands { AnnotationCommands(content: publication.content, remote: remoteStore) }
    private var bookmarkActive: Bool { controls.ready && controls.bookmarkState?.id != nil }

    private var nearBookEnd: Bool {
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

    private var resolvedScrolling: Bool {
        return controls.layout?.scrolling ?? appearance.scrolling
    }

    private var effectiveSystemDark: Bool {
        (systemColorScheme ?? colorScheme) == .dark
    }

    private var backgroundCacheKey: String {
        "bookdock.reader.lastBg.\(publication.content.bookKey).\(effectiveSystemDark ? "dark" : "light")"
    }

    private var globalBackgroundCacheKey: String {
        "bookdock.reader.lastGlobalBg.\(effectiveSystemDark ? "dark" : "light")"
    }

    private var endOfBookStateKey: String {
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

    private func formatEndOfBookDate(_ raw: String?) -> String? {
        guard let raw, !raw.isEmpty else { return nil }
        let parts = raw.split(separator: "-")
        if parts.count == 3, let month = Int(parts[1]), let day = Int(parts[2]), month >= 1, day >= 1 {
            let template = bookDockText("%lld月%lld日")
            return String(format: template, month, day)
        }
        return raw
    }

    private func syncEndOfBookState() {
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

    private var fallbackBackgroundColor: Color {
        if let hex = UserDefaults.standard.string(forKey: backgroundCacheKey)
            ?? UserDefaults.standard.string(forKey: globalBackgroundCacheKey),
           let cached = ReaderControls.Layout.color(hex) {
            return cached
        }
        return effectiveSystemDark
            ? ReaderAppearance.Palette.night.swatchColor
            : appearance.palette.swatchColor
    }

    @ViewBuilder
    private var readingContent: some View {
        let background = controls.layout?.background ?? fallbackBackgroundColor
        ZStack {
            background.ignoresSafeArea()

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
                        if recoveredContentProcess {
                            controls.ready = false
                            failure = bookDockText("阅读页面未能恢复，请重新打开书籍。")
                            return
                        }
                        recoveredContentProcess = true
                        controls.preparePublicationReload()
                        replacementVersion += 1
                    },
                    onTapZone: handleTapZone,
                    onNavigationFailure: { navigationFailed = true },
                    onInlineMediaFailure: { showToast(bookDockText("无法播放此音频或视频。"), style: .warning) },
                    onPlayMedia: { item in
                        pauseAutomatic()
                        controls.pauseAutoReading()
                        controls.speech.stop()
                        controls.pauseMediaOverlay()
                        mediaPlayback = MediaPlayback(player: AVPlayer(playerItem: item))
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
                    readingWordsPerMinute: readingWordsPerMinute
                )
                .id("\(controls.chineseConversion.rawValue):\(controls.cleanReading):\(replacementVersion)")
                .ignoresSafeArea()
                .allowsHitTesting(controls.ready)
                .accessibilityHidden(!controls.ready)
            }

            // WebKit can paint its default canvas before Foliate applies the theme.
            if initialized && !controls.ready {
                background
                    .ignoresSafeArea()
                    .transition(.identity)
            }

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
            } else if showLoadingIndicator && (!controls.ready || controls.sectionLoading) {
                if !controls.ready {
                    ReaderOpeningOverlay(
                        title: publication.title,
                        status: controls.coverLoading ? bookDockText("正在加载封面…") : bookDockText("正在打开…"),
                        onCancel: close
                    )
                    .transition(.opacity)
                } else {
                    ProgressView(controls.coverLoading ? bookDockText("正在加载封面…") : bookDockText("正在加载章节…"))
                        .padding(20)
                        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                        .transition(.opacity)
                        .allowsHitTesting(false)
                }
            }

            if let selection = controls.selection, dictionaryDraft == nil, translationDraft == nil {
                let selectedSearchText = (selection.text ?? "").split(whereSeparator: \.isWhitespace).joined(separator: " ")
                let existingMark = controls.selectedMarkID.flatMap { id in
                    records.marks.first { $0.id == id }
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
                        let revision = publication.content.revisionID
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

            if controls.ready, !speechPlaying,
               controls.mediaOverlayAvailable || (chromeVisible && (controls.mediaOverlayPlaying || controls.mediaOverlayPaused)) {
                VStack {
                    Spacer()
                    HStack {
                        Spacer()
                        if controls.mediaOverlayLoading {
                            ProgressView()
                                .frame(width: 44, height: 44)
                                .background(.regularMaterial, in: Circle())
                                .accessibilityLabel(bookDockText("正在加载音频…"))
                        } else {
                            Menu {
                                Button {
                                    controls.toggleMediaOverlay()
                                } label: {
                                    Label(controls.mediaOverlayPlaying ? bookDockText("暂停") : bookDockText("播放"),
                                          systemImage: controls.mediaOverlayPlaying ? "pause.fill" : "play.fill")
                                }
                                if controls.mediaOverlayPlaying || controls.mediaOverlayPaused {
                                    Button {
                                        controls.stopMediaOverlay()
                                    } label: {
                                        Label(bookDockText("停止"), systemImage: "stop.fill")
                                    }
                                }
                            } label: {
                                Image(systemName: controls.mediaOverlayPlaying ? "waveform" : "music.note")
                                    .foregroundStyle(.primary)
                                    .frame(width: 44, height: 44)
                                    .background(.regularMaterial, in: Circle())
                            }
                            .accessibilityLabel(controls.mediaOverlayLabel.isEmpty ? bookDockText("随书音频") : controls.mediaOverlayLabel)
                        }
                    }
                    .padding(.trailing, 16)
                    .padding(.bottom, chromeVisible ? 118 : (searchNavigatorVisible ? 70 : 12))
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
                chromeOverlay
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

            if let toast {
                VStack {
                    ToastBanner(message: toast)
                        .padding(.top, chromeVisible ? 58 : 12)
                        .allowsHitTesting(false)
                    Spacer()
                }
                .transition(.move(edge: .top).combined(with: .opacity))
            }
        }
    }

    private var readerActivityLifecycle: some View {
        readingContent
        .animation(.easeInOut(duration: 0.2), value: chromeVisible)
        .animation(.snappy(duration: 0.2), value: controls.selection != nil)
        .statusBarHidden(!chromeVisible && controls.ready)
        .task { await load() }
        .task(id: nearBookEnd) { await loadCompletionContext() }
        .task(id: records.sessions.count) { await loadReadingWordsPerMinute() }
        .task(id: endOfBookStateKey) { syncEndOfBookState() }
        .onAppear {
            readerVisible = true
            controls.command("setPrefetchActive", scenePhase == .active)
            ReaderAI.shared.setLocalBookToolExecutor { [weak controls] name, arguments, readingScope in
                guard let controls else { throw ReaderServiceError.unavailable }
                return try await controls.aiBookTool(name: name, arguments: arguments, readingScope: readingScope)
            }
            if let server, server.cachedAIStatus == nil {
                Task { _ = try? await server.readerAIStatus() }
            }
        }
        .onDisappear {
            readerVisible = false
            ReaderAI.shared.setLocalBookToolExecutor(nil)
            controls.speech.stop()
            controls.command("setPrefetchActive", false)
            pauseAutomatic()
            releaseTimerClaim()
            ReadingTimerFocus.release(timerFocusID)
        }
        .task {
            guard automaticTimingEnabled || isRemote else { return }
            while !Task.isCancelled {
                do { try await Task.sleep(for: .seconds(5)) } catch { break }
                updateAutomaticTimer()
                renewTimerClaim()
            }
        }
        .onReceive(controls.speech.$state.removeDuplicates()) { state in
            let speaking = state == .playing || state == .preparing
            if speaking && !speechPlaying {
                pauseAutomatic()
                controls.pauseMediaOverlay()
            }
            speechState = state
        }
        .onChange(of: speechPrefs) { _, preferences in
            ReaderPreferencesStore.saveSpeechPreferences(preferences)
        }
        .onChange(of: autoReadingPrefs) { _, preferences in
            ReaderPreferencesStore.saveAutoReadingPreferences(preferences)
        }
        .onChange(of: controls.autoReadingState?.errorMessage) { _, error in
            if let error, panel != .autoReading { showToast(error, style: .warning) }
        }
        .onReceive(controls.readingActivity) { anchor, activity in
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

    private var publicationLifecycle: some View {
        readerActivityLifecycle
        .onChange(of: controls.ready) { _, ready in
            guard ready else { return }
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
        .onChange(of: controls.position) { _, value in
            guard let value, value.fraction != nil else { return }
            defer { lastRecordedAnchor = value }
            guard let previous = lastRecordedAnchor, previous.cfi != value.cfi, controls.ready else { return }
            do {
                if isRemote {
                    try remoteStore?.enqueue(.progress(value, expectedUpdatedAt: nil), for: publication.content)
                } else {
                    records = try deviceRecords.apply(.position(value.fraction))
                }
            } catch { readerLog.debug("Position checkpoint skipped: \(error.localizedDescription, privacy: .public)") }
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
        .onChange(of: controls.layout?.backgroundHex) { _, hex in
            if let hex, trial == nil {
                UserDefaults.standard.set(hex, forKey: backgroundCacheKey)
                UserDefaults.standard.set(hex, forKey: globalBackgroundCacheKey)
            }
        }
        .task(id: "\(controls.ready)-\(controls.sectionLoading)") {
            if controls.ready && !controls.sectionLoading {
                withAnimation(.easeOut(duration: 0.15)) {
                    showLoadingIndicator = false
                }
                return
            }
            if !controls.ready && initiallyShowingLoadingIndicator {
                showLoadingIndicator = true
                return
            }
            showLoadingIndicator = false
            let delay: UInt64 = controls.ready ? 400_000_000 : 650_000_000
            try? await Task.sleep(nanoseconds: delay)
            if !Task.isCancelled && (!controls.ready || controls.sectionLoading) {
                withAnimation(.easeIn(duration: 0.15)) {
                    showLoadingIndicator = true
                }
            }
        }
    }

    private var readerLifecycle: some View {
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
            guard scenePhase == .active else { return }
            appearance.systemDark = (systemColorScheme ?? newScheme) == .dark
        }
        .onChange(of: systemColorScheme) { _, newScheme in
            guard scenePhase == .active else { return }
            appearance.systemDark = (newScheme ?? colorScheme) == .dark
        }
        .onChange(of: scenePhase) { _, phase in
            controls.command("setPrefetchActive", phase == .active)
            if phase == .active {
                appearance.systemDark = effectiveSystemDark
            }
            if phase != .active { pendingReadingJump = nil }
            if phase != .active, timerStart != nil { stopTimer() }
        }
    }

    private var readerPrimarySheets: some View {
        readerLifecycle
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
                    server: isRemote ? server : nil,
                    annotationCommands: annotationCommands,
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
        readerPrimarySheets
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
            Button(bookDockText("重试")) { controls.command("retryNavigation", "") }
            Button(bookDockText("取消"), role: .cancel) {}
        }
    }

    @ViewBuilder
    private var chromeOverlay: some View {
        VStack(spacing: 10) {
            ReaderTopBar(
                busy: busy,
                timerRunning: timerStart != nil,
                timerLocked: timerStart != nil || pendingTime != nil,
                canBookmark: controls.ready && controls.bookmarkState?.canToggle == true,
                bookmarkActive: bookmarkActive,
                autoReadingStatus: controls.autoReadingState?.status ?? .idle,
                canAutoRead: controls.ready && !controls.atBookEnd,
                speechState: speechState,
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
                }
                ReaderTimerPill(
                    timerRunning: timerStart != nil,
                    timerStart: timerStart,
                    busy: busy,
                    onToggleTimer: {
                        if timerStart != nil {
                            stopTimer()
                        } else {
                            startTimer()
                        }
                    }
                )
            }
            .padding(.horizontal, 16)

            if searchNavigatorVisible {
                Color.clear.frame(height: 50)
            } else {
                ReaderBottomBar(
                    canOpenContents: controls.ready,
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

    private var notesPanelView: some View {
        ReaderNotesSheet(
            bookTitle: publication.title,
            records: records,
            revisionID: publication.content.revisionID,
            busy: busy,
            chapters: controls.chapters,
            content: publication.content,
            annotationCommands: annotationCommands,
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

    private var dataPanelView: some View {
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

    private var appearanceSnapshot: ReaderAppearanceSnapshot {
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

    private var resourceOrderReceipts: [Int] {
        let scope = ReaderTheme.scope(for: server?.account)
        return ["fonts", "themes", "palettes", "css", "highlights"].map {
            ReadingOrderSync.shared.receipts[ReadingOrderSync.key(scope, $0)] ?? 0
        }
    }

    @ViewBuilder
    private func panelView(_ presented: Panel) -> some View {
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
                )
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
                onConfigure: {
                    reconfigureSpeechIfActive()
                }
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
            .onAppear {
                ReaderAI.shared.setLocalBookToolExecutor { name, arguments, scope in
                    try await executeLocalBookTool(name: name, arguments: arguments, readingScope: scope)
                }
            }
        }
    }

    @ViewBuilder
    private func trialEditor(_ request: ReaderTrial) -> some View {
        let scope = ReaderTheme.scope(for: server?.account)
        let fonts = appearanceSnapshot.fontOptions.filter { !$0.hidden(scope, 0) }
        switch request.draft {
        case .palette(let value):
            ReaderPaletteEditorSheet(initial: value, imageData: loadThemeImage) { draft in
                try await savePalette(draft)
                recordTrialComponent(.palette(draft), editorID: request.id)
            }
        case .css(let value):
            ReaderCssEditorSheet(initial: value, cursor: request.cursor, fonts: fonts, imageData: loadThemeImage) { draft in
                try await saveCssCard(draft)
                recordTrialComponent(.css(draft), editorID: request.id)
            }
        case .definition(let value):
            let instance = server?.accountInfo?.role == "owner" ? try? ReadingResources.instanceThemeLibrary(theme?.instanceThemes) : nil
            ReaderDefinitionEditor(
                draft: value, snapshot: appearanceSnapshot,
                library: ReaderComponentLibrary(
                    device: theme?.deviceThemes, account: theme?.customThemes, instance: instance,
                    connected: server?.account != nil, fonts: fonts, imageData: loadThemeImage,
                    savePalette: savePalette, saveCss: saveCssCard, themeCopy: themeCopy
                ),
                savedComponents: request.parent == nil ? request.saved : []
            ) { draft in
                try await saveThemeDefinition(draft)
                recordTrialComponent(.definition(draft), editorID: request.id)
            }
        }
    }

    private func recordTrialComponent(_ component: ReaderComponentDraft, editorID: UUID) {
        guard var editor = resumeTrial, editor.id == editorID, var parent = editor.parent else { return }
        parent.recordSavedComponent(component, in: &editor.saved)
        editor.parent = parent
        resumeTrial = editor
    }

    private func startTrial(_ request: ReaderTrial) throws {
        var library = try ReadingResources.themeLibraryObject(nil)
        var images: [ReaderImageRef] = []
        switch request.previewDraft {
        case .palette(var value):
            value.id = nil
            try ReaderThemeLibraryHelper.upsertPalette(value, in: &library)
            images = [value.wallpaper].compactMap { $0 }
        case .css(var value):
            value.id = nil
            try ReaderThemeLibraryHelper.upsertCssCard(value, in: &library)
            images = value.assets
        case .definition(var value):
            value.rule.enabled = true
            try ReaderThemeLibraryHelper.upsert(value.kind, id: nil, newID: request.draft.id, fields: value.fields(), in: &library)
        }
        var preview = theme ?? ReaderTheme()
        preview.trial = try ReaderTheme.serialize(library)
        var assets: [String: ReaderThemeResource] = [:]
        for image in images {
            guard let data = image.data else { continue }
            guard let source = CGImageSourceCreateWithData(data as CFData, nil),
                  let type = CGImageSourceGetType(source), let mime = UTType(type as String)?.preferredMIMEType else {
                throw PublicationError.invalid
            }
            assets[image.id] = ReaderThemeResource(mime: mime, data: data)
        }
        controls.trialImages = assets
        trialAccount = server?.account
        trialTheme = preview
        trial = request
        resumeTrial = nil
        awaitingTrialPanelDismissal = panel != nil
        panel = nil
        chromeVisible = false
        controls.applyAppearance(appearance, theme: preview)
    }

    private func finishTrial() {
        guard let trial else { return }
        controls.trialImages = [:]
        self.trial = nil
        trialTheme = nil
        controls.applyAppearance(appearance, theme: theme)
        if trialAccount == server?.account {
            resumeTrial = trial
            if !awaitingTrialPanelDismissal { panel = .trialEditor }
        }
    }

    private func panelDidDismiss() {
        if awaitingTrialPanelDismissal {
            awaitingTrialPanelDismissal = false
            if resumeTrial != nil {
                panel = .trialEditor
                return
            }
        } else if let editor = resumeTrial {
            if let parent = editor.parent {
                resumeTrial = ReaderTrial(draft: .definition(parent), saved: editor.saved)
                panel = .trialEditor
            } else {
                resumeTrial = nil
                panel = .appearance
            }
            return
        }
        if let queuedDraft {
            draft = queuedDraft
            self.queuedDraft = nil
        } else if let queuedShareDraft {
            shareDraft = queuedShareDraft
            self.queuedShareDraft = nil
        }
    }

    private func handleTapZone(_ zone: PublicationReader.TapZone) {
        if controls.footnoteOpen { return }
        if controls.selection != nil {
            controls.clearSelection()
            return
        }
        if resolvedScrolling || chromeVisible {
            chromeVisible.toggle()
            return
        }
        switch zone {
        case .left:
            controls.navigate("previous")
        case .right:
            controls.navigate("next")
        case .center:
            chromeVisible.toggle()
        }
    }

    func setReadingThemeMode(_ mode: String) {
        guard ["system", "light", "dark"].contains(mode) else { return }
        editReaderDefaults(["readingThemeMode": mode])
    }

    private var bookOverrideGroups: Set<ReaderSettingGroup> {
        let book = ReaderTheme.bookObject(theme?.bookSettings)
        var groups = Set<ReaderSettingGroup>()
        for group in ReaderSettingGroup.allCases where book[group.rawValue] != nil {
            groups.insert(group)
        }
        return groups
    }

    func selectReadingTheme(_ id: String) {
        applyThemePatch(kind: "theme", id: id)
    }

    private func applyThemePatch(kind: String, id: String?, mode: String? = nil) {
        guard let source = theme else { return }
        let forBook = bookOverrideGroups.contains(.theme)
        controls.resolveAppearancePatch(
            kind: kind,
            id: id,
            mode: mode,
            source: source,
            systemDark: effectiveSystemDark,
            forBook: forBook
        ) { fields in
            if forBook {
                do {
                    var book = ReaderTheme.bookObject(theme?.bookSettings)
                    book.removeValue(forKey: "editingBook")
                    book["theme"] = fields
                    try saveLocalBookSettings(book)
                } catch { showToast(BookDockServer.userFacingMessage(for: error), style: .error) }
            } else {
                editReaderDefaults(fields)
            }
        }
    }

    private func editReaderDefaults(_ fields: [String: Any]) {
        do {
            try editDeviceReaderConfig { ReaderTheme.editDefaults(fields, in: &$0) }
        } catch { showToast(BookDockServer.userFacingMessage(for: error), style: .error) }
    }

    private func editDeviceReaderConfig(_ edit: (inout [String: Any]) throws -> Void) throws {
        let updated = try ReaderTheme.updateDeviceConfig(edit)
        theme?.deviceConfig = updated
    }

    func updateReaderFields(_ changes: [String: Any], group: String) {
        var fields = changes
        if group == "layout" {
            let mode = resolvedScrolling ? "scroll" : "page"
            for key in ["pageWidth", "horizontalPadding", "verticalPadding"] {
                guard let value = changes[key] else { continue }
                fields[mode + key.prefix(1).uppercased() + key.dropFirst()] = value
            }
        }
        do {
            let isGroupOverride = ReaderSettingGroup(rawValue: group).map { bookOverrideGroups.contains($0) } ?? false
            if isGroupOverride {
                var book = ReaderTheme.bookObject(theme?.bookSettings)
                book.removeValue(forKey: "editingBook")
                let existing = book[group] as? [String: Any] ?? [:]
                book[group] = existing.merging(fields) { _, edited in edited }
                try saveLocalBookSettings(book)
            } else if let theme, let preset = theme.availablePresets.first(where: { $0.id == theme.activePresetId }) {
                let fromAccount = preset.fromAccount == true
                if fromAccount, let lineHeight = fields["lineHeight"] as? Double {
                    fields["lineHeight"] = min(2.5, max(1.2, lineHeight))
                }
                let patch = fields
                editPresetLibrary(fromAccount: fromAccount) {
                    try ReaderTheme.editPreset(preset.id, fields: patch, in: &$0)
                }
            } else {
                editReaderDefaults(fields)
            }
        } catch { showToast(BookDockServer.userFacingMessage(for: error), style: .error) }
    }

    private func activatePreset(_ id: String?) {
        ReaderTheme.activatePreset(id, for: server?.account)
        theme?.activePresetId = id
    }

    private func savePreset(_ name: String) {
        guard let snapshot = controls.layout?.values["presetSnapshot"] as? [String: Any] else { return }
        let entry: [String: Any] = ["id": UUID().uuidString, "name": name, "snapshot": snapshot]
        editPresetLibrary(fromAccount: server?.account != nil) { config in
            config["presets"] = (config["presets"] as? [[String: Any]] ?? []) + [entry]
        }
    }

    private func deletePreset(_ preset: ReaderPresetItem) {
        editPresetLibrary(fromAccount: preset.fromAccount == true) { config in
            config["presets"] = (config["presets"] as? [[String: Any]] ?? []).filter { $0["id"] as? String != preset.id }
        }
    }

    private func editPresetLibrary(fromAccount: Bool, edit: @escaping (inout [String: Any]) throws -> Void) {
        do {
            guard fromAccount else {
                try editDeviceReaderConfig(edit)
                return
            }
            guard let server, let account = server.account else { throw ServerError.status(401) }
            var config = try ReaderTheme.configObject(theme?.readingConfig)
            try edit(&config)
            theme?.readingConfig = try ReaderTheme.serialize(config)
            let previous = presetWrite
            presetWriteVersion += 1
            let version = presetWriteVersion
            presetWrite = Task { @MainActor in
                await previous?.value
                guard server.account == account else { return }
                do {
                    let saved = try await server.updateReaderConfig(edit)
                    if version == presetWriteVersion, server.account == account { theme?.readingConfig = saved }
                } catch {
                    if version == presetWriteVersion, server.account == account {
                        theme?.readingConfig = server.cachedReaderTheme(for: publication.content)?.readingConfig
                        showToast(BookDockServer.userFacingMessage(for: error), style: .error)
                    }
                }
            }
        } catch { showToast(BookDockServer.userFacingMessage(for: error), style: .error) }
    }

    private func saveLocalBookSettings(_ fields: [String: Any]) throws {
        try ReaderTheme.saveDeviceBookSettings(fields, for: publication.content)
        theme?.bookSettings = fields.isEmpty ? nil : try ReaderTheme.serialize(fields)
    }

    private func setBookOverrideGroup(_ group: ReaderSettingGroup, enabled: Bool) {
        do {
            var book = ReaderTheme.bookObject(theme?.bookSettings)
            book.removeValue(forKey: "editingBook")
            if enabled {
                if book[group.rawValue] == nil {
                    book[group.rawValue] = [String: Any]()
                }
            } else {
                book.removeValue(forKey: group.rawValue)
            }
            try saveLocalBookSettings(book)
        } catch { showToast(BookDockServer.userFacingMessage(for: error), style: .error) }
    }

    private func resetAllBookOverrides() {
        do {
            try saveLocalBookSettings([:])
        } catch { showToast(BookDockServer.userFacingMessage(for: error), style: .error) }
    }

    private func refreshReaderTheme(remote: Bool) async {
        if remote, let server {
            let account = server.account
            if let refreshed = await server.readerTheme(for: publication.content), !Task.isCancelled, server.account == account {
                theme = refreshed
            }
            return
        }
        theme = (theme ?? ReaderTheme()).withDeviceSettings(for: publication.content, account: server?.account)
    }

    private func applyCachedFontPreferences(from server: BookDockServer, account: ServerAccount) {
        guard server.account == account, let accountTheme = server.cachedReaderTheme(account: account) else { return }
        let cached = accountTheme.withDeviceSettings(for: publication.content, account: account)
        var current = theme ?? cached
        current.fontPreferences = cached.fontPreferences
        current.availableFonts = cached.availableFonts
        current.availableFontNames = cached.availableFontNames
        current.hiddenFontIDs = cached.hiddenFontIDs
        current.fontAliases = cached.fontAliases
        current.instanceFontIDs = cached.instanceFontIDs
        current.ownedAccountFontIDs = cached.ownedAccountFontIDs
        theme = current
    }

    private func importDeviceFont(_ url: URL) async throws {
        _ = try ReadingResources.addDeviceFont(url)
        await refreshReaderTheme(remote: false)
    }

    private func uploadDeviceFont(_ id: String) async throws {
        guard let server else { throw ServerError.status(401) }
        try await server.uploadDeviceFont(id)
        localFontOrder = ReaderTheme.deviceFontOrder
        await refreshReaderTheme(remote: true)
    }

    private func deleteFonts(_ fonts: [ReaderFontOption]) async throws {
        let account = server?.account
        let remote = fonts.filter { !$0.isDevice }
        do {
            for font in remote {
                guard font.canDelete, let account, let server, server.account == account else { throw ServerError.status(403) }
                try await server.deleteFont(font.id)
                guard server.account == account else { throw ServerError.status(403) }
            }
            try ReadingResources.removeDeviceFonts(Set(fonts.filter(\.isDevice).map(\.id)))
        } catch {
            if server?.account == account { await refreshReaderTheme(remote: !remote.isEmpty) }
            throw error
        }
        await refreshReaderTheme(remote: !remote.isEmpty)
    }

    private func exportFonts(_ fonts: [ReaderFontOption]) async throws -> URL {
        guard !fonts.isEmpty, fonts.allSatisfy(\.isServer) else { throw ReaderServiceError.invalidInput }
        let account = server?.account
        if fonts.count > 1, !fonts.contains(where: \.isDevice), let server, account != nil {
            return try await server.exportAccountFonts(ids: fonts.map(\.id)).url
        }
        var files: [CatalogFile] = []
        defer { for file in files { try? FileManager.default.removeItem(at: file.url) } }
        for font in fonts {
            if font.isDevice {
                let id = font.id
                files.append(try await Task.detached { try ReadingResources.exportDeviceFont(id) }.value)
            } else {
                guard let account, let server, server.account == account else { throw ServerError.status(403) }
                files.append(try await server.exportAccountFont(font.id))
                guard server.account == account else { throw ServerError.status(403) }
            }
        }
        let result = try await Task.detached { [files] in try ReadingResources.packageFonts(files) }.value
        guard server?.account == account else { throw ServerError.status(403) }
        return result
    }

    private func importThemePackage(_ url: URL) async throws {
        try await ThemePackageBridge.importPackage(url)
        await refreshReaderTheme(remote: false)
    }

    private func exportThemePackage(_ keys: Set<ReaderResourceKey>?) async throws -> CatalogFile {
        guard let keys else { return try await ThemePackageBridge.exportPackage(keys: nil) }
        guard !keys.contains(where: { $0.scope == .instance }) || server?.accountInfo?.role == "owner" else {
            throw ServerError.status(403)
        }
        var transfer = try ReaderThemeTransfer(theme: theme)
        for key in keys { try transfer.add(key) }
        return try await ThemePackageBridge.exportPackage(keys: transfer.selection, raw: ReaderTheme.serialize(transfer.result), server: server)
    }

    private func resetBuiltin(_ kind: String, _ id: String, _ scope: ReaderThemeResourceScope) async throws {
        let defaults = try ReadingResources.themeLibraryObject(DeviceCatalogStore().initialThemeLibrary())
        guard let original = ReaderThemeTransfer.find(kind, id, in: defaults) else { throw PublicationError.invalid }
        try await saveCard(kind, id: id, scope: scope, images: []) { library in
            try ReaderThemeLibraryHelper.upsert(kind, id: id, newID: id, fields: original, in: &library)
        }
    }

    private var themeCopy: ReaderThemeCopy {
        let account = server?.account
        return ReaderThemeCopy { kind, id, preferred in
            try await copyThemeResource(kind, id, preferred: preferred, account: account)
        }
    }

    private func copyThemeResource(_ kind: String, _ id: String, preferred: ReaderThemeResourceScope?, account: ServerAccount?) async throws {
        guard server?.account == account else { throw ServerError.status(403) }
        var transfer = try ReaderThemeTransfer(theme: theme)
        let builtin = ["themes", "palettes"].contains(kind) && ReaderThemeLibraryHelper.builtInPaletteIDs.contains(id)
        let defaultScope: ReaderThemeResourceScope = account == nil ? .device : .account
        let source = transfer.source(kind, id, preferred: preferred ?? (builtin ? defaultScope : nil)) ?? defaultScope
        let destination: ReaderThemeResourceScope = source == .device ? .device : defaultScope
        try transfer.addPersonalCopy(ReaderResourceKey(kind: kind, id: id, scope: source))
        var fonts: [String: String] = [:]
        if destination == .account, let server, let account {
            fonts = try await remoteThemeFonts(transfer.deviceFontIDs(), server: server, account: account)
        }
        for (original, copy) in try transfer.prepareImages(for: destination, fonts: fonts, copying: true) {
            guard server?.account == account else { throw ServerError.status(403) }
            let bytes = try await loadThemeImage(original)
            guard server?.account == account else { throw ServerError.status(403) }
            try await persistImages([ReaderImageRef(id: copy, name: copy, data: bytes)], scope: destination)
        }
        guard server?.account == account else { throw ServerError.status(403) }
        if destination == .device {
            try ReadingResources.editDeviceThemes { try transfer.writePersonalCopy(to: &$0) }
        } else {
            guard let server else { throw ServerError.status(401) }
            _ = try await server.editAccountThemes { try transfer.writePersonalCopy(to: &$0) }
        }
        if server?.account == account { await refreshReaderTheme(remote: destination == .account) }
    }

    private func saveThemeDefinition(_ draft: ReaderDefinition) async throws {
        let fields = try draft.fields()
        let id = draft.originalID ?? draft.id.uuidString.lowercased()
        try await saveCard(draft.kind, id: id, scope: draft.scope, images: []) { library in
            try ReaderThemeLibraryHelper.upsert(draft.kind, id: draft.originalID, newID: id, fields: fields, in: &library)
        }
    }

    private func loadThemeImage(_ id: String) async throws -> Data {
        if id.hasPrefix("device-") {
            return try await Task.detached { try ReadingResources.resource(kind: "image", id: id).data }.value
        }
        guard let server else { throw ReaderServiceError.unavailable }
        return try await server.readerThemeResource(kind: "image", id: id).data
    }

    private func persistImages(_ images: [ReaderImageRef], scope: ReaderThemeResourceScope) async throws {
        let account = server?.account
        for image in images {
            guard let data = image.data else { continue }
            let directory = scope == .device ? ReadingResources.directory : FileManager.default.temporaryDirectory.appending(component: UUID().uuidString)
            let file = directory.appending(component: scope == .device ? image.id : (image.name as NSString).lastPathComponent)
            try await Task.detached {
                try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
                try data.write(to: file, options: .atomic)
            }.value
            if scope == .account {
                defer { try? FileManager.default.removeItem(at: directory) }
                guard let server, server.account == account else { throw ServerError.status(401) }
                let uploaded = try await server.uploadThemeAsset(file, assetID: image.id)
                guard uploaded.id == image.id else { throw ServerError.invalidResponse }
            }
        }
    }

    private func savePalette(_ draft: ReaderPaletteDraft) async throws {
        try await saveCard("palettes", id: draft.resourceID, scope: draft.scope, images: [draft.wallpaper].compactMap { $0 }) {
            try ReaderThemeLibraryHelper.upsertPalette(draft, in: &$0)
        }
    }

    private func saveCssCard(_ draft: ReaderCssCardDraft) async throws {
        try await saveCard("css", id: draft.resourceID, scope: draft.scope, images: draft.assets) {
            try ReaderThemeLibraryHelper.upsertCssCard(draft, in: &$0)
        }
    }

    private func saveCard(_ kind: String, id: String, scope: ReaderThemeResourceScope, images: [ReaderImageRef],
                          edit: (inout [String: Any]) throws -> Void) async throws {
        if scope == .device {
            try await persistImages(images, scope: .device)
            try ReadingResources.editDeviceThemes(edit)
            await refreshReaderTheme(remote: false)
            return
        }
        guard let server, let account = server.account, let apiKind = ReaderThemeTransfer.kinds[kind] else {
            throw ServerError.status(401)
        }
        var transfer = try ReaderThemeTransfer(theme: theme)
        let builtin = ["themes", "palettes"].contains(kind) && ReaderThemeLibraryHelper.builtInPaletteIDs.contains(id)
        let source: ReaderThemeResourceScope = builtin ? .account : transfer.source(kind, id) ?? .account
        let publish = scope == .instance
        if publish || source == .instance {
            guard !builtin, server.accountInfo?.role == "owner" else { throw ServerError.status(403) }
        }
        if source == .device, transfer.contains(kind, id, in: .account) || transfer.contains(kind, id, in: .instance) {
            throw ServerError.status(409)
        }
        let raw: String?
        switch source {
        case .device: raw = theme?.deviceThemes
        case .account: raw = theme?.customThemes
        case .instance: raw = try ReadingResources.instanceThemeLibrary(theme?.instanceThemes)
        }
        var library = try ReadingResources.themeLibraryObject(raw)
        let original = ReaderThemeTransfer.find(kind, id, in: library)
        func checkDeviceSource(in current: [String: Any]) throws {
            guard let prior = ReaderThemeTransfer.find(kind, id, in: current), let original,
                  NSDictionary(dictionary: prior).isEqual(to: original) else { throw ServerError.status(409) }
        }
        try edit(&library)
        guard let edited = ReaderThemeTransfer.find(kind, id, in: library) else { throw PublicationError.invalid }
        let root = ReaderResourceKey(kind: kind, id: id, scope: source)
        try transfer.add(root, edited: edited)
        try await persistImages(images.filter { !$0.id.hasPrefix("device-") }, scope: .account)
        let fonts = try await remoteThemeFonts(transfer.deviceFontIDs(), server: server, account: account)
        for (local, remote) in try transfer.prepareImages(for: .account, fonts: fonts) {
            let bytes: Data
            if let draft = images.first(where: { $0.id == local })?.data { bytes = draft }
            else { bytes = try await loadThemeImage(local) }
            guard server.account == account else { throw ServerError.status(403) }
            try await persistImages([ReaderImageRef(id: remote, name: remote, data: bytes)], scope: .account)
        }
        guard server.account == account else { throw ServerError.status(403) }
        do {
            _ = try await server.editAccountThemes(publishing: publish ? transfer.publication : nil) { current in
                if source == .device {
                    try checkDeviceSource(in: ReadingResources.themeLibraryObject(ReadingResources.deviceThemes()))
                }
                try transfer.writePersonal(to: &current, root: root, publishing: publish)
            }
            guard server.account == account else { throw ServerError.status(403) }
            if source == .instance && !publish {
                let _: ServiceJSON = try await server.readingMutation("DELETE", ["reading-themes", "instance", apiKind, id], [:])
            }
            if source == .device {
                do {
                    try ReadingResources.editDeviceThemes { current in
                        try checkDeviceSource(in: current)
                        current[kind] = (current[kind] as? [[String: Any]] ?? []).filter { $0["id"] as? String != id }
                    }
                } catch where publish {
                    showToast(bookDockText("主题已发布，本机副本已保留。"), style: .warning)
                }
            }
        } catch {
            if server.account == account { await refreshReaderTheme(remote: true) }
            throw error
        }
        if server.account == account { await refreshReaderTheme(remote: true) }
    }

    private func remoteThemeFonts(_ ids: Set<String>, server: BookDockServer, account: ServerAccount) async throws -> [String: String] {
        var fonts: [String: String] = [:]
        for id in ids {
            guard server.account == account else { throw ServerError.status(403) }
            if let existing = try ReadingResources.fontEntries().first(where: { $0.id == id })?.accountResource {
                guard existing.account == account else { throw ReaderServiceError.unavailable }
                fonts[id] = existing.id
            } else {
                fonts[id] = try await server.copyDeviceFontToAccount(id, account: account)
            }
        }
        return fonts
    }

    private func deleteThemeCards(_ keys: Set<ReaderResourceKey>) async throws {
        let shared = keys.filter { $0.scope == .instance }
        let remote = keys.filter { $0.scope == .account }
        let local = keys.filter { $0.scope == .device }
        let needsServer = !shared.isEmpty || !remote.isEmpty
        let account = server?.account
        var undo = ReaderThemeDeletion(account: account)
        defer { if !undo.isEmpty && server?.account == account { deletion = undo } }
        do {
            if needsServer {
                guard let server, let account else { throw ServerError.status(401) }
                let instance = shared.isEmpty ? [:] : try await server.currentInstanceThemes()
                for key in shared {
                    guard server.account == account, server.accountInfo?.role == "owner",
                          let kind = ReaderThemeTransfer.kinds[key.kind],
                          let card = ReaderThemeTransfer.find(key.kind, key.id, in: instance) else { throw ServerError.status(403) }
                    let _: ServiceJSON = try await server.readingMutation("DELETE", ["reading-themes", "instance", kind, key.id], [:])
                    undo.shared.append(["kind": kind, "itemId": key.id, "payload": card])
                    guard server.account == account else { throw ServerError.status(403) }
                }
                if !remote.isEmpty {
                    var change: ReaderThemeDeletion.Change?
                    _ = try await server.editAccountThemes { library in
                        let before = library
                        ReaderThemeLibraryHelper.removeCards(remote, from: &library)
                        change = .init(before: before, after: library)
                    }
                    undo.personal = change
                }
            }
            if !local.isEmpty {
                var change: ReaderThemeDeletion.Change?
                try ReadingResources.editDeviceThemes { library in
                    let before = library
                    ReaderThemeLibraryHelper.removeCards(local, from: &library)
                    change = .init(before: before, after: library)
                }
                undo.device = change
            }
        } catch {
            if needsServer, server?.account == account { await refreshReaderTheme(remote: true) }
            throw error
        }
        await refreshReaderTheme(remote: needsServer)
    }

    private func undoThemeDeletion() async throws {
        guard var undo = deletion, undo.account == server?.account else { throw ServerError.status(403) }
        defer {
            if undo.account == server?.account { deletion = undo.isEmpty ? nil : undo }
        }
        let remote = !undo.shared.isEmpty || undo.personal != nil
        do {
            if remote {
                guard let server, let account = undo.account else { throw ServerError.status(401) }
                if !undo.shared.isEmpty {
                    guard server.accountInfo?.role == "owner" else { throw ServerError.status(403) }
                    let current = try await server.currentInstanceThemes()
                    guard server.account == account else { throw ServerError.status(403) }
                    for item in undo.shared {
                        guard let kind = ReaderThemeTransfer.kinds.first(where: { $0.value == item["kind"] as? String })?.key,
                              let id = item["itemId"] as? String,
                              ReaderThemeTransfer.find(kind, id, in: current) == nil else { throw ServerError.status(409) }
                    }
                    let _: ServiceJSON = try await server.readingMutation("POST", ["reading-themes", "instance"], ["items": undo.shared])
                    undo.shared = []
                }
                guard server.account == account else { throw ServerError.status(403) }
                if let change = undo.personal {
                    _ = try await server.editAccountThemes(change.restore)
                    undo.personal = nil
                }
            }
            if let change = undo.device {
                try ReadingResources.editDeviceThemes(change.restore)
                undo.device = nil
            }
        } catch {
            if server?.account == undo.account { await refreshReaderTheme(remote: remote) }
            throw error
        }
        if server?.account == undo.account { await refreshReaderTheme(remote: remote) }
    }

    private func load() async {
        guard !initialized else { return }
        appearance.systemDark = effectiveSystemDark
        appearance.reduceMotion = reduceMotion
        do {
            if isRemote {
                try loadRemoteSnapshot()
                automaticTimer.draft = try remoteStore?.automaticDraft(for: publication.content)
            } else {
                records = try deviceRecords.load()
                automaticTimer.draft = records.automaticDraft
            }
        } catch {
            readerLog.debug("Initial records load fallback: \(error.localizedDescription, privacy: .public)")
        }
        if !isRemote {
            replacementRules = ReadingRules.cachedDeviceReplacements(for: publication.content, server: server)
        }
        theme = server?.cachedReaderTheme(for: publication.content) ?? ReaderTheme.device(for: publication.content)
        syncChineseConversionFromTheme(theme)
        initialized = true
        if let server {
            if publication.refreshOpeningProgress {
                do {
                    try await remoteStore?.revalidateOpening(publication, from: server)
                } catch let error as ServerError where [401, 403, 404].contains(error.httpStatus ?? 0) {
                    controls.ready = false
                    failure = error.localizedDescription
                    return
                } catch PublicationError.revision {
                    showToast(bookDockText("书籍已有新版本，下次打开时将使用新版本。"), style: .info)
                    return
                } catch where BookDockServer.isTransportFailure(error) || error is CancellationError {
                    return
                } catch {
                    readerLog.debug("Background opening revalidation skipped: \(error.localizedDescription, privacy: .public)")
                }
            }
            let initialTheme = theme
            async let refreshTheme = server.readerTheme(for: publication.content)
            if !isRemote {
                // Keep the device publication's text transforms stable while refreshing the account caches for its next open.
                async let refreshRules = try? server.globalReplacementRules()
                if let refreshed = await refreshTheme, !Task.isCancelled,
                   theme == initialTheme, refreshed.chineseConversion == controls.chineseConversion {
                    theme = refreshed
                }
                _ = await refreshRules
                return
            }
            async let refreshedReplacements = ReadingRules.replacements(for: publication.content, server: server)
            if !publication.usingDownload {
                do {
                    try await remoteStore?.refreshRecords(publication.content, from: server)
                } catch where BookDockServer.isTransportFailure(error) || error is CancellationError {
                } catch {
                    readerLog.debug("Background records refresh skipped: \(error.localizedDescription, privacy: .public)")
                }
            }
            if let refreshed = await refreshTheme, !Task.isCancelled, theme == initialTheme,
               refreshed.chineseConversion == controls.chineseConversion {
                theme = refreshed
            }
            _ = await refreshedReplacements
        }
    }

    private func syncChineseConversionFromTheme(_ theme: ReaderTheme?) {
        controls.setChineseConversion(theme?.chineseConversion ?? .off)
        controls.setCleanReading(theme?.cleanReading ?? false)
    }

    private func loadRemoteSnapshot() throws {
        guard let remoteStore else { return }
        let (snapshot, pending) = try remoteStore.snapshot(publication.content)
        if !initialized {
            progress = snapshot.progress
            pendingPosition = pending?.cfi
        }
        if records.marks != snapshot.records.marks {
            records = snapshot.records
            showMarks()
        } else {
            records = snapshot.records
        }
    }

    private func queue(_ operation: RemoteReadingStore.Change) throws {
        guard let remoteStore else { throw ServerError.status(401) }
        try remoteStore.enqueue(operation, for: publication.content)
        try loadRemoteSnapshot()
    }

    private func connection() throws -> BookDockServer {
        guard isRemote, let server else { throw ServerError.status(401) }
        return server
    }

    private func openContents(_ tab: ReaderContentsSheet.Tab) {
        contentsTab = tab
        panel = .contents
    }

    private func search(_ term: String) {
        guard controls.ready, !term.isEmpty,
              term != lastSubmittedQuery || (!controls.searching && controls.searchFailed) else { return }
        lastSubmittedQuery = term
        selectedSearchMatchID = nil
        searchResultScrollPosition = nil
        searchResultScrollOffset = nil
        searchNavigatorVisible = false
        controls.search(term)
    }

    private func invalidateSearch() {
        lastSubmittedQuery = ""
        selectedSearchMatchID = nil
        searchResultScrollPosition = nil
        searchResultScrollOffset = nil
        searchNavigatorVisible = false
        controls.clearSearch()
    }

    private func selectSearchMatch(_ match: ReaderControls.SearchMatch, opensNavigator: Bool = false) {
        guard !searchNavigationPending else { return }
        let recordHistory = !searchNavigatorVisible
        searchNavigationPending = true
        Task { @MainActor in
            defer { searchNavigationPending = false }
            if await controls.jumpToSearchMatch(match, recordHistory: recordHistory) {
                selectedSearchMatchID = match.id
                searchResultScrollPosition = match.id
                searchResultScrollOffset = nil
                if opensNavigator {
                    searchNavigatorVisible = true
                    chromeVisible = false
                }
            } else {
                showToast(bookDockText("无法定位到该搜索结果"))
            }
        }
    }

    private func moveSearchMatch(from index: Int, by offset: Int) {
        let count = controls.matches.count
        guard count > 1 else { return }
        selectSearchMatch(controls.matches[(index + offset + count) % count])
    }

    private var visibleFriendIdeas: [ReaderIdea] {
        guard isRemote, theme?.showFriendIdeas ?? true else { return [] }
        return remoteIdeas.filter { !$0.own && $0.locationAvailable }
    }

    private func refreshRemoteIdeas() async {
        guard isRemote, let server else { return }
        var libraryID = publication.ideaLibraryID
        var listingID = publication.ideaListingID
        if (libraryID == nil || listingID == nil),
           case let .server(_, _, bookID, _) = publication.content,
           let detail = try? await server.detail(for: bookID) {
            libraryID = libraryID ?? detail.ideaLibraryID
            listingID = listingID ?? detail.ideaListingID
        }
        guard let libraryID, let listingID, !Task.isCancelled else { return }
        if let fetched = try? await server.readerIdeas(for: publication.content, libraryID: libraryID, listingID: listingID),
           !Task.isCancelled {
            remoteIdeas = fetched
            showMarks()
        }
    }

    private func resolvedIdeaPopoverItems(for event: ReaderControls.IdeaHitEvent) -> [ReaderIdeaPopoverItem] {
        let remoteByID = Dictionary(uniqueKeysWithValues: remoteIdeas.map { ($0.annotation.id, $0) })
        let ownByID = Dictionary(uniqueKeysWithValues: records.marks.filter { $0.type == .note }.map { ($0.id, $0) })
        let showFriends = theme?.showFriendIdeas ?? true
        return event.ideas.compactMap { hit in
            let anchor = ReaderAnchor(
                cfi: hit.cfi,
                text: hit.text,
                chapter: event.chapter,
                spineHref: hit.spineHref,
                textOffset: hit.textOffset
            )
            if let ownMark = ownByID[hit.id] {
                let remoteMeta = remoteByID[hit.id]
                let likes = remoteMeta?.likeCount ?? 0
                let comments = remoteMeta?.commentCount ?? 0
                let shared = ownMark.visibility == .shared || likes > 0 || comments > 0
                return ReaderIdeaPopoverItem(
                    id: ownMark.id,
                    mark: ownMark,
                    cfi: hit.cfi,
                    rect: hit.rect,
                    own: true,
                    authorName: nil,
                    likeCount: likes,
                    commentCount: comments,
                    isShared: shared,
                    anchor: anchor
                )
            }
            if showFriends, let friendIdea = remoteByID[hit.id], !friendIdea.own {
                return ReaderIdeaPopoverItem(
                    id: friendIdea.annotation.id,
                    mark: friendIdea.annotation,
                    cfi: hit.cfi,
                    rect: hit.rect,
                    own: false,
                    authorName: friendIdea.author.name,
                    authorAvatarKey: friendIdea.author.avatarKey,
                    likeCount: friendIdea.likeCount,
                    commentCount: friendIdea.commentCount,
                    isShared: true,
                    anchor: anchor
                )
            }
            return nil
        }
    }

    private func runQueuedPopoverActionIfNeeded() {
        guard let action = queuedPopoverAction else { return }
        queuedPopoverAction = nil
        guard readerVisible else { return }
        switch action {
        case let .draft(nextDraft):
            draft = nextDraft
        case let .share(nextShare):
            shareDraft = nextShare
        case let .delete(mark):
            requestDelete(mark)
        case let .detail(item):
            viewingIdea = item
        case let .list(items):
            viewingIdeaList = IdeaListPresentation(items: items)
        }
    }

    private func resolvedOverlappingHighlight(for event: ReaderControls.IdeaHitEvent) -> ReaderIdeaPopoverHighlightShortcut? {
        for hit in event.highlights {
            if let mark = records.marks.first(where: { $0.id == hit.id && $0.type == .highlight }) {
                return ReaderIdeaPopoverHighlightShortcut(mark: mark, hit: hit)
            }
        }
        return nil
    }

    private func showMarks() {
        controls.showMarks(records.marks, friendIdeas: visibleFriendIdeas, revision: publication.content.revisionID)
    }

    private func toggleBookmark() {
        run {
            guard let action = try await controls.bookmarkAction(), readerVisible else { return }
            if let id = action.id {
                guard let mark = records.marks.first(where: { $0.id == id && $0.type == .bookmark }) else { return }
                try deleteMark(mark)
            } else if let cfi = action.cfi, let title = action.text {
                let mark = ReaderMark(id: UUID().uuidString, type: .bookmark, cfiRange: cfi, cfiAnchor: cfi,
                    text: title, note: nil, chapter: action.chapter, style: "underline", color: "yellow",
                    revisionId: publication.content.revisionID, locationAvailable: true,
                    contextText: action.contextText, chapterHref: action.chapterHref)
                try annotationCommands.saveMark(mark, creating: true)
                try refreshAnnotations()
            }
        }
    }

    @discardableResult
    func addMark(_ type: ReaderMarkType, at anchor: ReaderAnchor, note: String? = nil, style: String? = nil,
                 color: String? = nil, images: [ReaderContentImage]? = nil,
                 visibility: ReaderVisibility? = nil) throws -> String {
        let markID = UUID().uuidString
        let resolvedStyle = style ?? (type == .highlight ? "highlight" : "underline")
        let resolvedColor = color ?? "yellow"
        let initial = ReaderMark(id: markID, type: type, cfiRange: anchor.cfi,
            cfiAnchor: nil, text: anchor.text ?? "", note: note,
            chapter: anchor.chapter, style: resolvedStyle,
            color: resolvedColor, revisionId: publication.content.revisionID, locationAvailable: true,
            visibility: isRemote && type == .note ? visibility : nil)
        try persistMark(initial, creating: true, images: images)
        return markID
    }

    func restyleMark(_ mark: ReaderMark, style: String, color: String) {
        run {
            var edited = mark
            edited.style = style
            edited.color = color
            try annotationCommands.saveMark(edited, creating: false)
            try refreshAnnotations()
        }
    }

    func editMark(_ mark: ReaderMark, text: String, images: [ReaderContentImage]? = nil,
                  visibility: ReaderVisibility? = nil) throws {
        var edited = mark
        if mark.type == .note {
            edited.note = text
            if isRemote { edited.visibility = visibility ?? edited.visibility }
        } else { edited.text = text }
        try persistMark(edited, creating: false, images: images)
    }

    private func persistMark(_ mark: ReaderMark, creating: Bool, images: [ReaderContentImage]?) throws {
        guard !busy, readerVisible else { throw ReaderServiceError.busy }
        try annotationCommands.saveMark(mark, creating: creating, images: images)
        // A refresh failure must not prompt a second write of an already saved mark.
        do { try refreshAnnotations() }
        catch { readerLog.debug("Annotation refresh skipped: \(error.localizedDescription, privacy: .public)") }
    }

    private func requestDelete(_ mark: ReaderMark) {
        if annotationCommands.undoAvailability(for: mark) == .beforeSubmission {
            deletingIdeaConfirmation = mark
        } else {
            delete(mark)
        }
    }

    private func delete(_ mark: ReaderMark) {
        run { try deleteMark(mark) }
    }

    private func deleteMark(_ mark: ReaderMark) throws {
        let commands = annotationCommands
        let deletion = try commands.delete(mark.id)
        if commands.undoAvailability(for: mark) == .afterDeletion {
            undoManager?.registerUndo(withTarget: controls) { _ in
                MainActor.assumeIsolated {
                    do {
                        try commands.undo(deletion)
                        if readerVisible { try refreshAnnotations() }
                    } catch {
                        if readerVisible { showToast(BookDockServer.userFacingMessage(for: error), style: .error) }
                    }
                }
            }
        }
        try refreshAnnotations()
    }

    private func refreshAnnotations() throws {
        if isRemote { try loadRemoteSnapshot() }
        else {
            records = try deviceRecords.load()
            showMarks()
        }
    }

    func setReplacementOverride(id: String, enabled: Bool?) async throws {
        guard !busy, readerVisible else { throw ReaderServiceError.busy }
        busy = true
        defer { busy = false }
        if isRemote {
            let server = try connection()
            let bookID = try server.readingScope(publication.content).book
            try await server.setReplacementOverride(id: id, bookID: bookID, enabled: enabled)
        } else {
            try ReadingRules.editDeviceRules { rules in
                let key = publication.content.bookKey
                var overrides = rules.overrides[key] ?? [:]
                overrides[id] = enabled
                rules.overrides[key] = overrides.isEmpty ? nil : overrides
            }
        }
        try await refreshReplacementRules()
    }

    private var currentReplacementRules: [ReaderReplacementRule] {
        replacementRules ?? publication.replacements
    }

    private var replacementExistingGroups: [String] {
        Array(Set(
            currentReplacementRules
                .filter { $0.matchType == "pattern" && $0.bookId == nil }
                .compactMap { $0.group?.trimmingCharacters(in: .whitespacesAndNewlines) }
                .filter { !$0.isEmpty }
        )).sorted { $0.localizedCompare($1) == .orderedAscending }
    }

    private func toggleBookReplacementRule(_ rule: ReaderReplacementRule, enabled: Bool) async throws {
        if isRemote {
            let server = try connection()
            _ = try await server.editReadingRule(.replacements, method: "PUT", path: [rule.id], fields: ["enabled": .boolean(enabled)])
        } else {
            try ReadingRules.editDeviceRules { rules in
                if let idx = rules.replacements.firstIndex(where: { $0.id == rule.id }) {
                    rules.replacements[idx].enabled = enabled
                }
            }
        }
        try await refreshReplacementRules()
    }

    private func replacementServer(for rule: ReaderReplacementRule) throws -> BookDockServer? {
        if isRemote {
            let server = try connection()
            _ = try server.readingScope(publication.content)
            return server
        }
        guard let account = rule.deviceBookAccount else { return nil }
        guard let server, server.account == account else { throw ServerError.status(403) }
        return server
    }

    private func saveReplacementDraft(_ draft: ReplacementRuleDraft, selection: ReaderAnchor?) async throws {
        if let initial = draft.initial {
            if let server = try replacementServer(for: initial) {
                var fields: [String: ServiceJSON] = [
                    "name": draft.name.map(ServiceJSON.string) ?? .null,
                    "group": draft.group.map(ServiceJSON.string) ?? .null,
                    "replacement": draft.replacement.map(ServiceJSON.string) ?? .null,
                    "enabled": .boolean(draft.enabled),
                ]
                if draft.scope == .point {
                    fields["originalText"] = .string(draft.pattern)
                } else {
                    fields["pattern"] = .string(draft.pattern)
                    fields["isRegex"] = .boolean(draft.isRegex)
                    fields["applyTo"] = .string(draft.applyTo)
                    if draft.scope == .global, let availability = draft.availability {
                        fields["availability"] = .string(availability)
                    }
                    if initial.matchType == "point" {
                        fields["matchType"] = .string("pattern")
                        if draft.scope == .global {
                            fields["bookId"] = .null
                        }
                    } else if draft.scope == .global && initial.bookId != nil {
                        fields["bookId"] = .null
                    } else if draft.scope == .book && initial.bookId == nil {
                        let bookID = try server.readingScope(publication.content).book
                        fields["bookId"] = .string(bookID)
                    }
                }
                _ = try await server.editReadingRule(.replacements, method: "PUT", path: [initial.id], fields: fields)
            } else {
                guard case .device(let deviceID, _) = publication.content else { throw ReaderServiceError.unavailable }
                try ReadingRules.editDeviceRules { rules in
                    guard let idx = rules.replacements.firstIndex(where: { $0.id == initial.id }) else {
                        throw ReaderServiceError.unavailable
                    }
                    if draft.scope == .point {
                        rules.replacements[idx].originalText = draft.pattern
                        rules.replacements[idx].replacement = draft.replacement
                        rules.replacements[idx].enabled = draft.enabled
                        rules.replacements[idx].name = nil
                        rules.replacements[idx].group = nil
                    } else {
                        rules.replacements[idx].matchType = "pattern"
                        rules.replacements[idx].pattern = draft.pattern
                        rules.replacements[idx].replacement = draft.replacement
                        rules.replacements[idx].isRegex = draft.isRegex
                        rules.replacements[idx].applyTo = draft.applyTo
                        rules.replacements[idx].enabled = draft.enabled
                        rules.replacements[idx].name = draft.name
                        rules.replacements[idx].group = draft.group
                        rules.replacements[idx].bookId = draft.scope == .book ? deviceID.uuidString : nil
                        rules.replacements[idx].spineHref = nil
                        rules.replacements[idx].textOffset = nil
                        rules.replacements[idx].originalText = nil
                        rules.replacements[idx].revisionId = nil
                        rules.replacements[idx].locationAvailable = nil
                    }
                }
            }
        } else {
            switch draft.scope {
            case .point:
                guard let selection,
                      let spineHref = selection.spineHref, !spineHref.isEmpty,
                      let textOffset = selection.textOffset, textOffset >= 0 else {
                    throw ReaderServiceError.invalidInput
                }
                if isRemote {
                    let server = try connection()
                    let bookID = try server.readingScope(publication.content).book
                    let fields: [String: ServiceJSON] = [
                        "matchType": .string("point"),
                        "bookId": .string(bookID),
                        "spineHref": .string(spineHref),
                        "textOffset": .number(Double(textOffset)),
                        "originalText": .string(draft.pattern),
                        "replacement": draft.replacement.map(ServiceJSON.string) ?? .null,
                        "revisionId": .string(publication.content.revisionID),
                        "enabled": .boolean(draft.enabled),
                    ]
                    _ = try await server.editReadingRule(.replacements, method: "POST", fields: fields)
                } else {
                    guard case .device(let deviceID, _) = publication.content else { throw ReaderServiceError.unavailable }
                    let rule = ReaderReplacementRule(
                        id: UUID().uuidString,
                        matchType: "point",
                        pattern: nil,
                        replacement: draft.replacement,
                        isRegex: false,
                        applyTo: "content",
                        enabled: draft.enabled,
                        spineHref: spineHref,
                        textOffset: textOffset,
                        originalText: draft.pattern,
                        revisionId: publication.content.revisionID,
                        bookId: deviceID.uuidString,
                        locationAvailable: true
                    )
                    try ReadingRules.editDeviceRules { rules in
                        rules.replacements.append(rule)
                    }
                }
            case .book:
                if isRemote {
                    let server = try connection()
                    let bookID = try server.readingScope(publication.content).book
                    let fields: [String: ServiceJSON] = [
                        "matchType": .string("pattern"),
                        "bookId": .string(bookID),
                        "pattern": .string(draft.pattern),
                        "replacement": draft.replacement.map(ServiceJSON.string) ?? .null,
                        "isRegex": .boolean(draft.isRegex),
                        "applyTo": .string(draft.applyTo),
                        "enabled": .boolean(draft.enabled),
                        "name": draft.name.map(ServiceJSON.string) ?? .null,
                    ]
                    _ = try await server.editReadingRule(.replacements, method: "POST", fields: fields)
                } else {
                    guard case .device(let deviceID, _) = publication.content else { throw ReaderServiceError.unavailable }
                    let rule = ReaderReplacementRule(
                        id: UUID().uuidString,
                        matchType: "pattern",
                        pattern: draft.pattern,
                        replacement: draft.replacement,
                        isRegex: draft.isRegex,
                        applyTo: draft.applyTo,
                        enabled: draft.enabled,
                        bookId: deviceID.uuidString,
                        name: draft.name
                    )
                    try ReadingRules.editDeviceRules { rules in
                        rules.replacements.append(rule)
                    }
                }
            case .global:
                if let server {
                    var fields: [String: ServiceJSON] = [
                        "matchType": .string("pattern"),
                        "pattern": .string(draft.pattern),
                        "replacement": draft.replacement.map(ServiceJSON.string) ?? .null,
                        "isRegex": .boolean(draft.isRegex),
                        "applyTo": .string(draft.applyTo),
                        "enabled": .boolean(draft.enabled),
                        "name": draft.name.map(ServiceJSON.string) ?? .null,
                        "group": draft.group.map(ServiceJSON.string) ?? .null,
                    ]
                    if let availability = draft.availability {
                        fields["availability"] = .string(availability)
                    }
                    _ = try await server.editReadingRule(.replacements, method: "POST", fields: fields)
                } else {
                    let rule = ReaderReplacementRule(
                        id: UUID().uuidString,
                        matchType: "pattern",
                        pattern: draft.pattern,
                        replacement: draft.replacement,
                        isRegex: draft.isRegex,
                        applyTo: draft.applyTo,
                        enabled: draft.enabled,
                        bookId: nil,
                        name: draft.name,
                        group: draft.group
                    )
                    try ReadingRules.editDeviceRules { rules in
                        rules.replacements.append(rule)
                    }
                }
            }
        }
        if selection != nil {
            controls.clearSelection()
        }
        try await refreshReplacementRules()
    }

    private func deleteBookReplacementRule(_ rule: ReaderReplacementRule) async throws {
        if let server = try replacementServer(for: rule) {
            try await server.deleteReplacement(rule.id)
        } else {
            try ReadingRules.editDeviceRules { rules in
                rules.replacements.removeAll { $0.id == rule.id }
            }
        }
        try await refreshReplacementRules()
    }

    private func loadReplacementMatchCounts() async {
        let patternRules = currentReplacementRules.filter {
            $0.matchType == "pattern" && !($0.pattern?.isEmpty ?? true)
        }
        let signature = ([publication.content.bookKey, publication.content.revisionID] + patternRules
            .map { "\($0.id)|\($0.pattern ?? "")|\($0.isRegex)|\($0.applyTo)" }
            .sorted())
            .joined(separator: "\n")
        if signature == replacementCountsKey { return }
        replacementCounts = [:]
        replacementCountsKey = nil
        guard !patternRules.isEmpty else {
            replacementCountsKey = signature
            return
        }
        let payloads: [[String: Any]] = patternRules.map { rule in
            [
                "id": rule.id,
                "pattern": rule.pattern ?? "",
                "isRegex": rule.isRegex,
                "applyTo": rule.applyTo,
            ]
        }
        if isRemote && !publication.usingDownload, let server {
            do {
                if let result = try await server.countReplacementMatches(content: publication.content, rules: payloads) {
                    guard !Task.isCancelled, readerVisible else { return }
                    if result.complete {
                        replacementCounts = result.counts
                        replacementCountsKey = signature
                    }
                    return
                }
            } catch {
                // Only a missing endpoint (nil result above) falls back to local scanning;
                // network/busy/cancellation errors stop here without pulling the book.
                return
            }
        }
        let localPayloads: [[String: Any]] = patternRules.map { rule in
            [
                "id": rule.id,
                "matchType": "pattern",
                "pattern": rule.pattern ?? "",
                "isRegex": rule.isRegex,
                "applyTo": rule.applyTo,
            ]
        }
        if let result = await controls.countReplacementMatches(rules: localPayloads),
           !Task.isCancelled, readerVisible, result.complete {
            replacementCounts = result.counts
            replacementCountsKey = signature
        }
    }

    func refreshReplacementRules() async throws {
        let rules = await ReadingRules.replacements(for: publication.content, server: server)
        guard readerVisible, !Task.isCancelled else { throw CancellationError() }
        applyReplacementRules(rules)
    }

    private func applyReplacementRules(_ rules: [ReaderReplacementRule]) {
        guard rules != (replacementRules ?? publication.replacements) else { return }
        pauseAutomatic()
        controls.speech.stop()
        controls.pauseAutoReading()
        controls.clearSelection()
        controls.preparePublicationReload()
        replacementRules = rules
        replacementVersion += 1
    }

    private func toggleAutoReadingFromMenu() {
        if let status = controls.autoReadingState?.status, status == .running || status == .paused {
            controls.stopAutoReading()
        } else {
            beginAutoReading()
        }
    }

    private func performAutoReadingAction() {
        if controls.autoReadingState?.status == .running {
            controls.pauseAutoReading()
        } else {
            beginAutoReading()
        }
    }

    private func beginAutoReading() {
        guard controls.ready, !controls.atBookEnd else { return }
        let mode = resolvedScrolling ? autoReadingPrefs.mode : .timed
        controls.startAutoReading(mode: mode, speed: autoReadingPrefs.speed)
        panel = nil
        chromeVisible = false
    }

    private func toggleSpeechFromMenu() {
        switch controls.speech.state {
        case .idle, .failed:
            beginSpeech()
        case .preparing, .playing, .paused:
            controls.speech.stop()
        }
    }

    private func resolveSpeechEngine() -> ReaderSpeech.Engine? {
        switch speechPrefs.engine {
        case .system:
            return .system(voiceID: speechPrefs.voiceID)
        case .edge:
            return .edge(server: server, account: server?.account, voice: speechPrefs.voiceID)
        case .deviceService:
            guard let idString = speechPrefs.serviceID,
                  let uuid = UUID(uuidString: idString),
                  let service = DeviceTTSStore.shared.service(id: uuid),
                  service.enabled,
                  DeviceTTSStore.shared.hasCredentials(for: service) else {
                return nil
            }
            return .device(service: service, voice: speechPrefs.voiceID)
        case .service:
            guard let server, let account = server.account, let serviceID = speechPrefs.serviceID, !serviceID.isEmpty else {
                return nil
            }
            return .instance(server: server, account: account, serviceID: serviceID, voice: speechPrefs.voiceID)
        }
    }

    private func reconfigureSpeechIfActive() {
        guard controls.speech.state == .preparing || controls.speech.state == .playing || controls.speech.state == .paused,
              let engine = resolveSpeechEngine() else { return }
        controls.speech.updateConfiguration(engine: engine, rate: speechPrefs.rate)
    }

    private func beginSpeech() {
        if startSpeech() {
            panel = nil
            chromeVisible = false
        } else {
            panel = .speech
        }
    }

    private func startSpeech(fromCFI: String? = nil) -> Bool {
        guard controls.ready, let engine = resolveSpeechEngine() else {
            controls.speech.fail(ReaderSpeech.PlaybackError.unavailable)
            return false
        }
        if case let .instance(server, account, serviceID, _) = engine {
            Task { @MainActor in
                if let services = try? await server.speechServices() {
                    await DeviceTTSStore.shared.syncPersonalServices(services: services, account: account, server: server)
                }
                _ = try? await server.speechVoices(serviceID: serviceID)
            }
        } else if case let .edge(server, account, _) = engine, let server, let account {
            Task { @MainActor in
                if let services = try? await server.speechServices() {
                    await DeviceTTSStore.shared.syncPersonalServices(services: services, account: account, server: server)
                }
            }
        }
        controls.stopAutoReading()
        controls.speech.start(engine: engine, rate: speechPrefs.rate, title: publication.title, fromCFI: fromCFI)
        if controls.speech.state == .preparing {
            let content = publication.content
            let currentServer = server
            Task { @MainActor in
                let data: Data?
                switch content {
                case let .device(bookID, _):
                    data = try? DeviceLibrary.coverData(bookID)
                case let .server(_, _, bookVersionID, _):
                    data = await currentServer?.coverData(for: bookVersionID)
                }
                if let data, let image = UIImage(data: data) {
                    controls.speech.updateArtwork(image)
                }
            }
        }
        return controls.speech.state == .preparing
    }

    @MainActor
    private func preparedAIChatStore(selection: ReaderAnchor?) -> ReaderAIChatStore {
        if let existing = aiChatStore, existing.matches(content: publication.content, server: server) {
            existing.attachSelection(selection)
            return existing
        }
        let created = ReaderAIChatStore(
            content: publication.content,
            server: server,
            initialSelection: selection
        )
        aiChatStore = created
        return created
    }

    @MainActor
    func sendAIMessage(conversationID: String, prompt: String, selection: ReaderAnchor?,
                       includeChapter: Bool, chapterIndices: [Int] = [],
                       command: ReaderAICommandChoice? = nil,
                       readingScope: String = "to_here", enabledTools: [String] = ReaderAI.serverToolNames,
                       assistantModeID: String? = nil, assistantModePrompt: String? = nil,
                       onUpdate: (InstanceAIJob) -> Void = { _ in }) async throws -> ReaderAIConversation {
        ReaderAI.shared.setLocalBookToolExecutor { name, arguments, scope in
            try await executeLocalBookTool(name: name, arguments: arguments, readingScope: scope)
        }
        var context = try await controls.aiContext(selection: selection, includeChapter: includeChapter)
        if !chapterIndices.isEmpty && context.chapterReferences?.isEmpty != false {
            let refs = chapterIndices.compactMap { idx -> ReaderAIContext.ChapterReference? in
                guard controls.chapters.indices.contains(idx) else { return nil }
                let chapter = controls.chapters[idx]
                return ReaderAIContext.ChapterReference(
                    chapterIndex: idx,
                    chapterTitle: chapter.title,
                    text: "",
                    chapterHref: chapter.href
                )
            }
            if !refs.isEmpty {
                context = context.withChapterReferences(refs)
            }
        }
        guard readerVisible, !Task.isCancelled else { throw CancellationError() }
        return try await ReaderAI.shared.send(conversationID: conversationID, content: publication.content,
            server: server, prompt: prompt, attachment: context, command: command,
            readingScope: readingScope, enabledTools: enabledTools, assistantModeID: assistantModeID,
            assistantModePrompt: assistantModePrompt) { update in
                if readerVisible { onUpdate(update) }
            }
    }

    @MainActor
    private func executeLocalBookTool(name: String, arguments: [String: Any], readingScope: String) async throws -> String {
        guard name == "list_annotations" || name == "search_annotations" else {
            return try await controls.aiBookTool(name: name, arguments: arguments, readingScope: readingScope)
        }
        let query = (arguments["query"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() ?? ""
        let limit = min(max((arguments["limit"] as? Int) ?? 50, 1), 100)
        var items = records.marks.filter { $0.type == .highlight || $0.type == .note }
        if name == "search_annotations", !query.isEmpty {
            items = items.filter { mark in
                mark.text.lowercased().contains(query)
                    || (mark.note?.lowercased().contains(query) ?? false)
                    || (mark.chapter?.lowercased().contains(query) ?? false)
            }
        }
        let payload: [[String: Any]] = items.prefix(limit).map { mark in
            var row: [String: Any] = [
                "id": mark.id,
                "type": mark.type.rawValue,
                "text": mark.text,
            ]
            if let note = mark.note, !note.isEmpty { row["note"] = note }
            if let chapter = mark.chapter, !chapter.isEmpty { row["chapter"] = chapter }
            if let cfi = mark.cfiRange, !cfi.isEmpty { row["cfiRange"] = cfi }
            if let href = mark.chapterHref, !href.isEmpty { row["chapterHref"] = href }
            return row
        }
        guard JSONSerialization.isValidJSONObject(payload) else { return "[]" }
        return String(data: try JSONSerialization.data(withJSONObject: payload), encoding: .utf8) ?? "[]"
    }

    @MainActor
    private func jumpToAICitation(_ citation: InstanceAICitation) -> Bool {
        if let citationRevision = citation.revisionId,
           !citationRevision.isEmpty,
           citationRevision != publication.content.revisionID {
            return false
        }
        let cfi = citation.sourceCfi?.trimmingCharacters(in: .whitespacesAndNewlines)
        let href = citation.chapterHref?.trimmingCharacters(in: .whitespacesAndNewlines)
        let quote = citation.quote?.trimmingCharacters(in: .whitespacesAndNewlines) ?? citation.excerpt.trimmingCharacters(in: .whitespacesAndNewlines)
        let hasCfi = (cfi?.isEmpty == false && cfi != "none")
        let hasHref = (href?.isEmpty == false && controls.chapters.contains { $0.href == href || $0.href.hasPrefix((href ?? "") + "#") })
        let hasIndex = controls.chapters.indices.contains(citation.chapterIndex)
        guard hasCfi || hasHref || hasIndex else { return false }
        controls.jumpToCitation(
            cfi: hasCfi ? cfi : nil,
            href: hasHref ? href : nil,
            chapterIndex: citation.chapterIndex,
            quote: quote.isEmpty ? nil : quote
        )
        panel = nil
        return true
    }

    @MainActor
    private func saveAIMessageAsIdea(text: String, sourceContext: ReaderAIContext?) throws {
        guard let cfi = sourceContext?.cfiRange, !cfi.isEmpty, cfi != "none" else {
            throw ReaderServiceError.unavailable
        }
        let anchor = ReaderAnchor(
            cfi: cfi,
            text: sourceContext?.selection.isEmpty == false ? sourceContext?.selection : nil,
            chapter: sourceContext?.chapterTitle,
            spineHref: sourceContext?.chapterHref
        )
        _ = try addMark(.note, at: anchor, note: text)
    }

    private func setReadStatus(_ status: ReaderReadStatus) {
        run {
            if isRemote {
                try queue(.status(status))
                return
            }
            records = try deviceRecords.apply(.status(status))
        }
    }

    func finishReading() {
        guard nearBookEnd, !busy else { return }
        controls.stopAutoReading()
        if timerStart != nil { stopTimer() }
        if pendingTime != nil {
            finishAfterSavingTime = true
            return
        }
        finishAfterSavingTime = false
        run { try await markReadingFinished() }
    }

    private func openEndReviewEditor() {
        if isRemote {
            guard let server,
                  let context = completionReviewContext,
                  let versionID = context.composer.bookVersionId else { return }
            endReviewEditor = EndReviewEditorPresentation(
                mode: .server(bookVersionID: versionID, composer: context.composer, existing: context.own, server: server)
            )
            return
        }
        let existing = (try? deviceRecords.review()) ?? completionDeviceReview
        endReviewEditor = EndReviewEditorPresentation(
            mode: .device(content: publication.content, existing: existing)
        )
    }

    private func markReadingFinished() async throws {
        guard settleAutomatic() else { throw CocoaError(.fileWriteUnknown) }
        if isRemote {
            guard let remoteStore else { throw ServerError.status(401) }
            try await remoteStore.finishReading(publication.content, using: connection())
            try loadRemoteSnapshot()
            await loadCompletionContext(force: true)
        } else {
            records = try deviceRecords.apply(.status(.finished))
            await loadCompletionContext(force: true)
        }
    }

    private func loadCompletionContext(force: Bool = false) async {
        guard nearBookEnd else { return }
        let request = UUID()
        completionRequest = request

        if !isRemote {
            let review = try? deviceRecords.review()
            let finishedCount: Int = {
                guard let books = try? DeviceBook.list(includeRemoved: true) else {
                    return records.status == .finished ? 1 : 0
                }
                var count = 0
                for book in books where book.removeReadingData != true {
                    if let rec = try? DeviceReadingRecords(content: book.content).load(), rec.status == .finished {
                        count += 1
                    }
                }
                return count
            }()
            guard nearBookEnd, completionRequest == request, !Task.isCancelled else { return }
            completionDeviceReview = review
            completionFinishedBooksCount = finishedCount
            return
        }

        guard let server = try? connection() else { return }
        let versionID: String? = {
            if case let .server(_, _, id, _) = publication.content { return id }
            return nil
        }()
        let today = ReaderTime.dateString(Int(Date.now.timeIntervalSince1970 * 1000), in: .current)
        async let ledgerTask: BookDockServer.ReadingBookOverview.Ledger? = try? server.readingCompletionLedger(for: publication.content)
        async let summaryTask: BookDockServer.ReadingSummary? = try? server.readingSummary(today: today)
        async let reviewTask: InstanceReviewContext? = {
            guard let versionID else { return nil }
            return try? await server.cachedReviewContext(bookVersionID: versionID, force: force)
        }()

        let (ledger, summary, review) = await (ledgerTask, summaryTask, reviewTask)
        guard nearBookEnd, completionRequest == request, !Task.isCancelled else { return }
        if let ledger { completionLedger = ledger }
        if let finished = summary?.scope?.finishedBooks { completionFinishedBooksCount = finished }
        if let review { completionReviewContext = review }
    }

    private func loadReadingWordsPerMinute() async {
        if case let .device(bookID, revisionID) = publication.content {
            guard let book = try? DeviceLibrary.book(bookID), book.content.revisionID == revisionID else { return }
            let wordCount = await DeviceReadingStatistics.cacheEpubWordCount(book)
            if !Task.isCancelled {
                readingWordsPerMinute = DeviceReadingStatistics.wordsPerMinute(
                    for: records.sessions,
                    revision: revisionID,
                    wordCount: wordCount
                )
            }
            return
        }
        guard let server = try? connection(),
              let scope = try? server.readingScope(publication.content),
              let overview = try? await server.readingBookOverview(bookID: scope.book),
              !Task.isCancelled else { return }
        bookOverview = overview
        completionLedger = overview.ledger
        readingWordsPerMinute = overview.stats.wordsPerMinute
    }

    private func startTimer() {
        finishAfterSavingTime = false
        guard ReadingTimerFocus.acquire(timerFocusID, manual: true, pause: {}) else { return }
        refreshAutomaticDraft()
        guard settleAutomatic() else {
            ReadingTimerFocus.release(timerFocusID)
            return
        }
        guard ReadingTimerFocus.acquire(timerFocusID, manual: true, pause: {}) else { return }
        manualStartAnchor = controls.position
        timerStart = Date()
        timerUptime = ProcessInfo.processInfo.systemUptime
        timeZone = .current
        timerClaimAt = AutomaticReadingTimer.now
        renewTimerClaim(force: true)
    }

    private func stopTimer() {
        guard let started = timerStart, let uptime = timerUptime else { return }
        timerStart = nil
        timerUptime = nil
        ReadingTimerFocus.release(timerFocusID)
        releaseTimerClaim()
        let seconds = Int(min(86_400, max(0, ProcessInfo.processInfo.systemUptime - uptime)))
        let from = manualStartAnchor
        manualStartAnchor = nil
        guard seconds > 0 else { return }
        let start = Int(started.timeIntervalSince1970 * 1_000)
        let to = controls.position
        let ordered = from?.fraction.flatMap { low in to?.fraction.map { low <= $0 } } ?? false
        pendingTime = ReaderTime(id: UUID().uuidString, startedAt: start, endedAt: start + seconds * 1_000,
            durationSeconds: seconds, date: ReaderTime.dateString(start, in: timeZone), timezone: timeZone.identifier,
            source: "manual", revisionId: publication.content.revisionID,
            startCfi: ordered ? from?.cfi : nil, endCfi: ordered ? to?.cfi : nil,
            startFraction: ordered ? from?.fraction : nil, endFraction: ordered ? to?.fraction : nil)
    }

    private func saveTime(_ time: ReaderTime) {
        guard let original = pendingTime else { return }
        let finish = finishAfterSavingTime
        run {
            try await commitManualTime(time, original: original)
            pendingTime = nil
            finishAfterSavingTime = false
            if finish { try await markReadingFinished() }
        }
    }

    func commitManualTime(_ time: ReaderTime, original: ReaderTime, replaceSessionIDs: [String] = []) async throws {
        let unchanged = time.date == original.date && time.startedAt == original.startedAt &&
            time.endedAt == original.endedAt && time.durationSeconds == original.durationSeconds && time.timezone == original.timezone
        let timezone = time.timezone ?? timeZone.identifier
        if unchanged {
            if isRemote {
                let server = try connection()
                do {
                    try await server.addReadingTime(original, timezone: timezone, content: publication.content,
                                                    replaceSessionIds: replaceSessionIDs)
                } catch where replaceSessionIDs.isEmpty && BookDockServer.isTransportFailure(error) {
                    try queue(.time(original, timezone))
                    return
                }
                try? await remoteStore?.refreshRecords(publication.content, from: server)
                try loadRemoteSnapshot()
            } else {
                records = try deviceRecords.apply(.archiveTime(original, replacing: Set(replaceSessionIDs)))
            }
        } else {
            let input = ArchiveTimeInput(date: time.date, durationSeconds: time.durationSeconds,
                startedAt: time.startedAt, timezone: timezone, replaceSessionIDs: replaceSessionIDs,
                startFraction: time.startFraction, endFraction: time.endFraction)
            _ = try await ArchiveCommands.addTime(input, requestID: time.id, content: publication.content, server: server)
            if isRemote, let server {
                try? await remoteStore?.refreshRecords(publication.content, from: server)
                try loadRemoteSnapshot()
            } else {
                records = try deviceRecords.load()
            }
        }
    }

    private var automaticBodyVisible: Bool {
        automaticTimingEnabled && !speechPlaying && readerVisible && scenePhase == .active && controls.ready && failure == nil &&
            panel == nil && mediaPlayback == nil && draft == nil && timerStart == nil && pendingTime == nil
    }

    private func close() {
        pauseAutomatic()
        releaseTimerClaim()
        onClose()
    }

    private func observeAutomatic(_ anchor: ReaderAnchor, activity: AutomaticReadingTimer.Activity) {
        guard automaticBodyVisible, anchor.fraction != nil else { return }
        let uptime = ProcessInfo.processInfo.systemUptime
        let now = AutomaticReadingTimer.now
        if automaticTimer.isRunning && activity != .passive {
            automaticTimer.pauseIfIdle(uptime: uptime)
            if !automaticTimer.isRunning { suspendAutomaticDraft() }
        }
        let wasRunning = automaticTimer.isRunning
        if !wasRunning {
            guard activity != .passive, ReadingTimerFocus.acquire(timerFocusID, manual: false, pause: pauseAutomatic) else { return }
            refreshAutomaticDraft()
        }
        automaticTimer.observe(anchor, activity: activity, revision: publication.content.revisionID, now: now, uptime: uptime)
        guard activity != .passive, automaticTimer.isRunning else { return }
        timerClaimAt = max(now, (timerClaimAt ?? 0) + 1)
        if !wasRunning { updateAutomaticTimer() }
        renewTimerClaim(force: !wasRunning)
    }

    private func updateAutomaticTimer() {
        guard readerVisible, automaticTimer.draft != nil else { return }
        let uptime = ProcessInfo.processInfo.systemUptime
        let wasRunning = automaticTimer.isRunning
        automaticTimer.pauseIfIdle(uptime: uptime)
        if wasRunning && !automaticTimer.isRunning { suspendAutomaticDraft() }
        guard let snapshot = automaticTimer.snapshot(uptime: uptime) else { return }
        if !automaticTimer.isRunning {
            if snapshot.expiresAt <= AutomaticReadingTimer.now { refreshAutomaticDraft() }
        } else if snapshot.time.durationSeconds >= 86_400 ||
            (snapshot.time.fragments?.count ?? 0) >= 5_000 || (snapshot.time.coverage?.count ?? 0) >= 5_000 {
            _ = settleAutomatic()
        } else if wasRunning {
            do { try saveAutomatic(snapshot) }
            catch { timerLog.error("Unable to checkpoint automatic reading: \(error.localizedDescription, privacy: .public)") }
        }
    }

    private func pauseAutomatic() {
        guard automaticTimer.isRunning else { return }
        automaticTimer.pause(uptime: ProcessInfo.processInfo.systemUptime)
        suspendAutomaticDraft()
    }

    private func suspendAutomaticDraft() {
        ReadingTimerFocus.release(timerFocusID)
        releaseTimerClaim()
        do { try saveAutomatic(automaticTimer.draft) }
        catch { timerLog.error("Unable to suspend automatic reading: \(error.localizedDescription, privacy: .public)") }
    }

    private func refreshAutomaticDraft() {
        guard !automaticTimer.isRunning else { return }
        do {
            if isRemote {
                automaticTimer.draft = try remoteStore?.automaticDraft(for: publication.content)
            } else {
                records = try deviceRecords.load()
                automaticTimer.draft = records.automaticDraft
            }
        } catch { timerLog.error("Unable to load automatic reading: \(error.localizedDescription, privacy: .public)") }
    }

    @discardableResult
    private func settleAutomatic() -> Bool {
        pauseAutomatic()
        guard let draft = automaticTimer.draft else { return true }
        do {
            try saveAutomatic(nil, settling: draft)
            automaticTimer.draft = nil
            return true
        } catch {
            timerLog.error("Unable to settle automatic reading: \(error.localizedDescription, privacy: .public)")
            return false
        }
    }

    private func saveAutomatic(_ draft: AutomaticReadingDraft?, settling: AutomaticReadingDraft? = nil) throws {
        if isRemote {
            guard let remoteStore else { throw ServerError.status(401) }
            try remoteStore.saveAutomaticDraft(draft, settling: settling, for: publication.content)
        } else {
            records = try deviceRecords.apply(.automaticDraft(draft, settling: settling?.settled))
        }
    }

    private func renewTimerClaim(force: Bool = false) {
        guard isRemote, let server, let activityAt = timerClaimAt, timerStart != nil || automaticTimer.isRunning else { return }
        let now = AutomaticReadingTimer.now
        guard force || now - lastClaimRequestAt >= 10_000 else { return }
        lastClaimRequestAt = now
        leaseGeneration += 1
        let generation = leaseGeneration
        let manual = timerStart != nil
        let deviceID = RemoteReadingStore.timerDeviceID
        Task { @MainActor in
            do {
                let granted = try await server.claimReadingTimer(deviceID: deviceID, activityAt: activityAt, manual: manual)
                guard generation == leaseGeneration else {
                    if granted && timerClaimAt == nil { try? await server.releaseReadingTimer(deviceID: deviceID, activityAt: activityAt) }
                    return
                }
                if !granted && !manual { pauseAutomatic() }
            } catch let error as ServerError where !manual && generation == leaseGeneration && [401, 403].contains(error.httpStatus ?? 0) {
                pauseAutomatic()
            } catch {}
        }
    }

    private func releaseTimerClaim() {
        guard let activityAt = timerClaimAt else { return }
        leaseGeneration += 1
        timerClaimAt = nil
        if isRemote, let server {
            let id = RemoteReadingStore.timerDeviceID
            Task { try? await server.releaseReadingTimer(deviceID: id, activityAt: activityAt) }
        }
    }

    private func run(_ operation: @escaping () async throws -> Void) {
        guard !busy else { return }
        busy = true
        Task { @MainActor in
            defer { busy = false }
            do { try await operation() }
            catch { showToast(BookDockServer.userFacingMessage(for: error), style: .error) }
        }
    }

    private func showToast(_ text: String, style: ToastMessage.Style = .info) {
        toastTask?.cancel()
        withAnimation(.easeInOut(duration: 0.2)) {
            toast = ToastMessage(style: style, text: text)
        }
        toastTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(2.6))
            guard !Task.isCancelled else { return }
            withAnimation(.easeInOut(duration: 0.2)) {
                toast = nil
            }
        }
    }
}
