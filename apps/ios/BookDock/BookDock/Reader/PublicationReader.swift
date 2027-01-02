import AVFoundation
import Combine
import OSLog
import SwiftUI
import WebKit

final class ReaderControls: ObservableObject {
    enum ChineseConversion: String, Codable, CaseIterable, Identifiable {
        case off, simplified, traditional

        var id: String { rawValue }

        var label: String {
            switch self {
            case .off: return bookDockText("原文")
            case .simplified: return bookDockText("简体")
            case .traditional: return bookDockText("繁体")
            }
        }
    }

    enum AutoReadingMode: String, Codable {
        case timed, smooth
    }

    struct AutoReadingState: Decodable {
        enum Status: String, Decodable { case idle, running, paused }
        let status: Status
        let mode: AutoReadingMode
        let speed: Int
        let error: String?
        let stepStartedAt: Double?
        let stepDuration: Double?
        let stepRemaining: Double?

        var errorMessage: String? {
            guard let error, !error.isEmpty else { return nil }
            return error == "reader.autoReadingFailed" ? bookDockText("自动阅读失败") : error
        }
    }

    struct Chapter {
        let title: String
        let href: String
        var depth: Int = 0
    }

    struct SearchMatch: Decodable, Identifiable {
        let cfi: String
        let title: String?
        let pre: String
        let match: String
        let post: String
        var id: String { cfi }
    }

    struct Layout {
        let fontSize: Int
        let lineHeight: Double
        let scrolling: Bool
        let background: Color?
        let values: [String: Any]

        static func color(_ raw: Any?) -> Color? {
            guard let raw = raw as? String, raw.count == 7, raw.first == "#",
                  let value = UInt32(raw.dropFirst(), radix: 16) else { return nil }
            return Color(red: Double((value >> 16) & 255) / 255, green: Double((value >> 8) & 255) / 255,
                         blue: Double(value & 255) / 255)
        }

        static func uiColor(_ raw: Any?) -> UIColor? {
            guard let raw = raw as? String, raw.count == 7, raw.first == "#",
                  let value = UInt32(raw.dropFirst(), radix: 16) else { return nil }
            return UIColor(
                red: CGFloat((value >> 16) & 255) / 255,
                green: CGFloat((value >> 8) & 255) / 255,
                blue: CGFloat(value & 255) / 255,
                alpha: 1
            )
        }

        var selectionTintColor: UIColor? {
            Self.uiColor(values["primary"]) ?? Self.uiColor(values["foreground"])
        }

        init?(_ raw: Any?) {
            guard let fields = raw as? [String: Any], let size = fields["fontSize"] as? Double,
                  (12...64).contains(size), let lineHeight = fields["lineHeight"] as? Double,
                  (1...3).contains(lineHeight), let scrolling = fields["scrolling"] as? Bool else { return nil }
            fontSize = Int(size.rounded())
            self.lineHeight = lineHeight
            self.scrolling = scrolling
            background = Self.color(fields["background"])
            values = fields
        }
    }

    @Published var layout: Layout?
    @Published fileprivate(set) var horizontalPaddingLimit: Double = 0
    @Published var ready = false
    @Published var coverLoading = false
    @Published var sectionLoading = false
    @Published var jumping = false
    @Published var chapters: [Chapter] = []
    @Published var position: ReaderAnchor?
    struct BookmarkState: Equatable {
        let cfi: String
        let id: String?
        let canToggle: Bool
    }

    struct BookmarkAction: Decodable {
        let id: String?
        let cfi: String?
        let text: String?
        let contextText: String?
        let chapter: String?
        let chapterHref: String?
    }

    struct AnnotationHit: Equatable, Identifiable {
        let id: String
        let cfi: String
        let text: String
        let rect: CGRect?
        let spineHref: String?
        let textOffset: Int?
        let isFriend: Bool
    }

    struct IdeaHitEvent: Equatable {
        let ideas: [AnnotationHit]
        let highlights: [AnnotationHit]
        let chapter: String?
        let token = UUID()
    }

    struct SelectionGeometry: Equatable {
        let boundingRect: CGRect
        let focusRect: CGRect
        let lineHeight: CGFloat
        let fontSize: CGFloat
        let preferBelow: Bool
        let isNative: Bool
    }

    @Published fileprivate(set) var bookmarkState: BookmarkState?
    let readingActivity = PassthroughSubject<(ReaderAnchor, AutomaticReadingTimer.Activity), Never>()
    @Published var selection: ReaderAnchor?
    @Published var selectionRect: CGRect?
    @Published var selectionGeometry: SelectionGeometry?
    @Published var selectedMarkID: String?
    @Published var activeIdeaHit: IdeaHitEvent?
    lazy var speech = ReaderSpeech(controls: self)
    @Published var matches: [SearchMatch] = []
    @Published var searching = false
    @Published var searchProgress: Double?
    @Published var searchFailed = false
    @Published var searchTruncated = false
    @Published var searchHistory: [String] = []
    @Published var currentChapterHref: String?
    fileprivate var searchMatchIDs: Set<String> = []
    @Published fileprivate(set) var atBookEnd = false
    @Published fileprivate(set) var inLastSection = false
    @Published fileprivate(set) var canGoBack = false
    @Published fileprivate(set) var canGoForward = false
    @Published fileprivate(set) var footnoteOpen = false
    @Published fileprivate(set) var autoReadingState: AutoReadingState?
    @Published fileprivate(set) var mediaOverlayAvailable = false
    @Published fileprivate(set) var mediaOverlayPlaying = false
    @Published fileprivate(set) var mediaOverlayPaused = false
    @Published fileprivate(set) var mediaOverlayLoading = false
    @Published fileprivate(set) var mediaOverlayLabel = ""
    @Published fileprivate(set) var mediaOverlayMetadata = MediaOverlayMetadata()
    var onInlineMediaPlaying: (() -> Void)?
    private var nextMediaOverlayRequest: Int64 = 0
    private var mediaOverlaySectionRequests: [Int64: CheckedContinuation<MediaOverlayMetadata?, Never>] = [:]
    @Published private(set) var chineseConversion = ChineseConversion(rawValue:
        UserDefaults.standard.string(forKey: "bookdock.reader.chineseConversion") ?? "") ?? .off
    @Published private(set) var cleanReading = false
    fileprivate(set) var conversionPosition: String?
    private(set) var searchGeneration = 0
    weak var view: WKWebView?
    weak var curlHost: PageCurlHostController?
    @Published fileprivate(set) var navigationActive = false
    private weak var marksView: WKWebView?
    private var requestedMarks: [[String: String]]?
    private var marksRequestID: UUID?
    private weak var lastThemeView: WKWebView?
    private var lastAppliedTheme: ReaderTheme?
    private var hasAppliedTheme = false
    private var appearanceRequestID: UUID?

    func navigate(_ action: String, chapter: Chapter? = nil) {
        command(action, chapter?.href ?? "")
    }

    func turnPage(_ direction: PageCurlHostController.TurnDirection) {
        if curlHost?.performAnimatedTurn(direction: direction) != true {
            navigate(direction.rawValue)
        }
    }

    func setNativeCurl(_ enabled: Bool) {
        command("setNativeCurl", enabled)
    }

    func seek(to fraction: Double) {
        command("fraction", min(1, max(0, fraction)))
    }

    func goBack() {
        command("goBack", "")
    }

    func goForward() {
        command("goForward", "")
    }

    func prepareMediaOverlay() {
        command("mediaOverlay", "prepare")
    }

    func highlightMediaOverlayCue(sectionIndex: Int, cueIndex: Int) {
        view?.evaluateJavaScript(
            "window.bookdockReader?.mediaOverlay('highlight', { sectionIndex: \(sectionIndex), cueIndex: \(cueIndex) })",
            completionHandler: nil
        )
    }

    func clearMediaOverlayHighlight() {
        command("mediaOverlay", "clearHighlight")
    }

    func loadMediaOverlaySection(_ sectionIndex: Int) async -> MediaOverlayMetadata? {
        guard ready, let view else { return nil }
        nextMediaOverlayRequest += 1
        let requestID = nextMediaOverlayRequest
        return await withCheckedContinuation { continuation in
            mediaOverlaySectionRequests[requestID] = continuation
            view.evaluateJavaScript(
                "window.bookdockReader?.mediaOverlay('loadSection', { requestId: \(requestID), sectionIndex: \(sectionIndex) })",
                completionHandler: nil
            )
            Task { @MainActor [weak self] in
                try? await Task.sleep(nanoseconds: 10_000_000_000)
                if let pending = self?.mediaOverlaySectionRequests.removeValue(forKey: requestID) {
                    pending.resume(returning: nil)
                }
            }
        }
    }

    fileprivate func resolveMediaOverlaySection(requestID: Int64, metadata: MediaOverlayMetadata?) {
        if let pending = mediaOverlaySectionRequests.removeValue(forKey: requestID) {
            pending.resume(returning: metadata)
        }
    }

    func toggleMediaOverlay() {
        command("mediaOverlay", "toggle")
    }

    func stopMediaOverlay() {
        command("mediaOverlay", "stop")
    }

    func pauseMediaOverlay() {
        command("mediaOverlay", "pause")
    }

    func preparePublicationReload() {
        if let position { conversionPosition = position.cfi }
        ready = false
        horizontalPaddingLimit = 0
        coverLoading = false
        sectionLoading = false
        jumping = false
        bookmarkState = nil
        atBookEnd = false
        inLastSection = false
        canGoBack = false
        canGoForward = false
        footnoteOpen = false
        autoReadingState = nil
        mediaOverlayAvailable = false
        mediaOverlayPlaying = false
        mediaOverlayPaused = false
        mediaOverlayLoading = false
        mediaOverlayLabel = ""
        mediaOverlayMetadata = MediaOverlayMetadata()
        selection = nil
        selectionRect = nil
        selectionGeometry = nil
        selectedMarkID = nil
        activeIdeaHit = nil
        currentChapterHref = nil
        hasAppliedTheme = false
        lastAppliedTheme = nil
        lastThemeView = nil
        appearanceRequestID = nil
        curlHost?.setAppearanceUpdating(false)
        clearSearch()
    }

    func setChineseConversion(_ mode: ChineseConversion) {
        guard mode != chineseConversion else { return }
        speech.stop()
        preparePublicationReload()
        chineseConversion = mode
    }

    func setCleanReading(_ enabled: Bool) {
        guard enabled != cleanReading else { return }
        speech.stop()
        preparePublicationReload()
        cleanReading = enabled
    }

    func startAutoReading(mode: AutoReadingMode? = nil, speed: Int? = nil) {
        speech.stop()
        sendAutoReading("start", mode: mode, speed: speed)
    }

    func configureAutoReading(mode: AutoReadingMode, speed: Int) {
        sendAutoReading("configure", mode: mode, speed: speed)
    }

    func pauseAutoReading() { sendAutoReading("pause") }

    func stopAutoReading() { sendAutoReading("stop") }

    private func sendAutoReading(_ action: String, mode: AutoReadingMode? = nil, speed: Int? = nil) {
        struct Request: Encodable {
            let action: String
            let mode: AutoReadingMode?
            let speed: Int?
        }
        command("autoReading", Request(action: action, mode: mode, speed: speed))
    }

    func clearSelection() {
        selection = nil
        selectionRect = nil
        selectionGeometry = nil
        selectedMarkID = nil
        deselectNativeSelection()
    }

    func setFocusedAnnotation(_ cfi: String?, isFriend: Bool = false) {
        struct Payload: Encodable {
            let cfi: String
            let isFriend: Bool
        }
        command("setFocusedAnnotation", Payload(cfi: cfi ?? "", isFriend: isFriend))
    }

    func dismissIdeaPopover() {
        activeIdeaHit = nil
        setFocusedAnnotation(nil)
    }

    func deselectNativeSelection() {
        command("clearSelection", "")
    }

    private func parseSpeechSegment(_ payload: [String: Any]) -> ReaderSpeech.Segment? {
        guard let text = payload["text"] as? String,
              let cfi = payload["cfi"] as? String,
              cfi.hasPrefix("epubcfi("),
              !text.isEmpty, text.utf16.count <= 20_000 else { return nil }
        let lang = (payload["language"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
        let sectionIndex = (payload["sectionIndex"] as? NSNumber)?.intValue ?? -1
        let chapter = (payload["chapter"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
        return ReaderSpeech.Segment(
            text: text,
            cfi: cfi,
            language: lang?.isEmpty == false ? lang : nil,
            sectionIndex: sectionIndex,
            chapter: chapter?.isEmpty == false ? chapter : nil
        )
    }

    func speechCommand(_ action: String, segment: ReaderSpeech.Segment? = nil,
                       range: NSRange? = nil) async throws -> ReaderSpeech.Segment? {
        guard ready, let view else { throw ReaderServiceError.unavailable }
        var arguments: [String: Any] = ["action": action]
        if let segment { arguments["segment"] = ["text": segment.text, "cfi": segment.cfi] }
        if let range { arguments["start"] = range.location; arguments["length"] = range.length }
        let result: Any = try await withCheckedThrowingContinuation { continuation in
            view.callAsyncJavaScript("return await window.bookdockReader.speech(request)", arguments: ["request": arguments],
                                     in: nil, in: .page, completionHandler: { result in
                continuation.resume(with: result)
            })
        }
        guard self.view === view else { throw CancellationError() }
        guard let payload = result as? [String: Any] else { return nil }
        guard let parsed = parseSpeechSegment(payload) else { throw ReaderServiceError.invalidResponse }
        return parsed
    }

    func speechPeek() async -> [ReaderSpeech.Segment] {
        await speechSegmentList(["action": "peek"])
    }

    func speechBatch(limit: Int = 48) async -> [ReaderSpeech.Segment] {
        await speechSegmentList(["action": "batch", "limit": max(1, min(128, limit))])
    }

    private func speechSegmentList(_ arguments: [String: Any]) async -> [ReaderSpeech.Segment] {
        guard ready, let view else { return [] }
        do {
            let result: Any = try await withCheckedThrowingContinuation { continuation in
                view.callAsyncJavaScript(
                    "return await window.bookdockReader.speech(request)",
                    arguments: ["request": arguments],
                    in: nil,
                    in: .page,
                    completionHandler: { continuation.resume(with: $0) }
                )
            }
            guard self.view === view, let items = result as? [[String: Any]] else { return [] }
            return items.compactMap(parseSpeechSegment)
        } catch {
            return []
        }
    }

    func aiContext(selection: ReaderAnchor?, includeChapter: Bool) async throws -> ReaderAIContext {
        struct Context: Decodable {
            let index: Int
            let title: String?
            let href: String?
            let paragraph: String?
            let text: String?
        }
        guard ready, let view, selection == nil || self.selection == selection else {
            throw ReaderServiceError.unavailable
        }
        let originalPosition = position
        let raw: Any = try await withCheckedThrowingContinuation { continuation in
            view.callAsyncJavaScript("return window.bookdockReader.aiContext(cfi, includeChapter)",
                arguments: ["cfi": selection?.cfi as Any? ?? NSNull(), "includeChapter": includeChapter],
                in: nil, in: .page, completionHandler: { continuation.resume(with: $0) })
        }
        guard self.view === view, !Task.isCancelled,
              selection.map({ self.selection == $0 }) ?? (position == originalPosition) else { throw CancellationError() }
        let context = try JSONDecoder().decode(Context.self, from: JSONSerialization.data(withJSONObject: raw))
        let chapter = context.text.flatMap { text in
            text.isEmpty ? nil : ReaderAIContext.ChapterReference(chapterIndex: context.index, chapterTitle: context.title, text: text)
        }
        return try ReaderAIContext(selection: selection, paragraph: context.paragraph, chapter: chapter,
                                   chapterIndex: context.index, chapterHref: context.href)
    }

    func aiAttachment(at index: Int) async throws -> ReaderAIContext.ChapterReference {
        guard ready, let view, chapters.indices.contains(index), !chapters[index].href.isEmpty else {
            throw ReaderServiceError.invalidInput
        }
        try Task.checkCancellation()
        let chapter = chapters[index]
        let next = chapters.dropFirst(index + 1).first { !$0.href.isEmpty }
        let raw = try await view.callAsyncJavaScript("return await window.bookdockReader.aiAttachment(href, nextHref)",
            arguments: ["href": chapter.href, "nextHref": next?.href ?? ""], in: nil, contentWorld: .page)
        try Task.checkCancellation()
        guard self.view === view, let text = raw as? String, !text.isEmpty else { throw ReaderServiceError.invalidResponse }
        return .init(chapterIndex: index, chapterTitle: String(chapter.title.prefix(240)), text: text, chapterHref: chapter.href)
    }

    func aiBookTool(name: String, arguments: [String: Any], readingScope: String) async throws -> String {
        guard ready, let view else { throw ReaderServiceError.unavailable }
        let id = UUID().uuidString
        try Task.checkCancellation()
        return try await withTaskCancellationHandler {
            let request: [String: Any] = ["id": id, "name": name, "arguments": arguments, "readingScope": readingScope]
            let raw = try await view.callAsyncJavaScript(
                "return JSON.stringify(await window.bookdockReader.aiBookTool(request))",
                arguments: ["request": request], in: nil, contentWorld: .page)
            try Task.checkCancellation()
            guard self.view === view, let result = raw as? String else { throw ReaderServiceError.invalidResponse }
            return result
        } onCancel: {
            Task { @MainActor [weak view] in
                view?.callAsyncJavaScript("window.bookdockReader.cancelAiRead(id)",
                                          arguments: ["id": id], in: nil, in: .page, completionHandler: nil)
            }
        }
    }

    func jumpToCitation(cfi: String?, href: String?, chapterIndex: Int, quote: String?) {
        guard ready, let view else { return }
        let args: [String: Any] = [
            "cfi": cfi as Any? ?? NSNull(),
            "href": href as Any? ?? NSNull(),
            "chapterIndex": chapterIndex,
            "quote": quote as Any? ?? NSNull(),
        ]
        view.callAsyncJavaScript(
            "return await window.bookdockReader.jumpToCitation(request)",
            arguments: ["request": args],
            in: nil, in: .page, completionHandler: { _ in }
        )
    }

    func command(_ action: String, _ value: any Encodable) {
        struct Arguments: Encodable {
            let action: String
            let value: any Encodable

            func encode(to encoder: Encoder) throws {
                var box = encoder.unkeyedContainer()
                try box.encode(action)
                try value.encode(to: box.superEncoder())
            }
        }
        guard ready, let arguments = try? JSONEncoder().encode(Arguments(action: action, value: value)),
              let json = String(data: arguments, encoding: .utf8) else { return }
        view?.evaluateJavaScript("(([action, value]) => { void window.bookdockReader[action](value) })(\(json))")
    }

    func bookmarkAction() async throws -> BookmarkAction? {
        guard ready, let view, let expected = bookmarkState, expected.canToggle else { return nil }
        let raw: Any = try await withCheckedThrowingContinuation { continuation in
            view.callAsyncJavaScript("return window.bookdockReader.bookmarkAction({ cfi, id, label })",
                arguments: ["cfi": expected.cfi, "id": expected.id as Any? ?? NSNull(), "label": bookDockText("书签")],
                in: nil, in: .page, completionHandler: { continuation.resume(with: $0) })
        }
        guard ready, self.view === view, bookmarkState == expected, !Task.isCancelled, !(raw is NSNull) else { return nil }
        return try JSONDecoder().decode(BookmarkAction.self, from: JSONSerialization.data(withJSONObject: raw))
    }

    var trialImages: [String: ReaderThemeResource] = [:]

    func applyAppearance(_ appearance: ReaderAppearance, theme: ReaderTheme?) {
        guard ready, let view else { return }
        struct Update: Encodable {
            let appearance: ReaderAppearance
            let includeSource: Bool
            let source: ReaderTheme?

            enum CodingKeys: String, CodingKey {
                case appearance
                case source
            }

            func encode(to encoder: Encoder) throws {
                var container = encoder.container(keyedBy: CodingKeys.self)
                try container.encode(appearance, forKey: .appearance)
                if includeSource {
                    if let source {
                        try container.encode(source, forKey: .source)
                    } else {
                        try container.encodeNil(forKey: .source)
                    }
                }
            }
        }
        let includeSource = !hasAppliedTheme || lastThemeView !== view || lastAppliedTheme != theme
        guard let data = try? JSONEncoder().encode(Update(appearance: appearance, includeSource: includeSource, source: theme)),
              let json = String(data: data, encoding: .utf8) else { return }
        hasAppliedTheme = true
        lastThemeView = view
        lastAppliedTheme = theme
        let requestID = UUID()
        appearanceRequestID = requestID
        let host = curlHost
        host?.setAppearanceUpdating(true)
        view.callAsyncJavaScript(
            "return await window.bookdockReader.appearance(JSON.parse(payload))",
            arguments: ["payload": json],
            in: nil,
            in: .page
        ) { [weak self, weak view, weak host] result in
            guard let self, let view, self.view === view, self.appearanceRequestID == requestID else { return }
            if case .failure = result { self.hasAppliedTheme = false }
            host?.setAppearanceUpdating(false)
        }
    }

    func resolveAppearancePatch(
        kind: String,
        id: String?,
        mode: String?,
        source: ReaderTheme,
        systemDark: Bool,
        forBook: Bool,
        apply: @escaping ([String: Any]) -> Void
    ) {
        struct Action: Encodable {
            let kind: String
            let id: String?
            let mode: String?
        }
        struct Request: Encodable {
            let source: ReaderTheme
            let systemDark: Bool
            let action: Action
            let forBook: Bool
        }
        let request = Request(
            source: source,
            systemDark: systemDark,
            action: Action(kind: kind, id: id, mode: mode),
            forBook: forBook
        )
        guard ready, let data = try? JSONEncoder().encode(request),
              let json = String(data: data, encoding: .utf8) else { return }
        view?.evaluateJavaScript("window.bookdockReader.appearancePatch(\(json))") { value, _ in
            if let fields = value as? [String: Any] { apply(fields) }
        }
    }

    func showMarks(_ marks: [ReaderMark], friendIdeas: [ReaderIdea] = [], revision: String) {
        guard ready, let view else { return }
        var visible = marks.compactMap { mark -> [String: String]? in
            guard mark.type != .bookmark, let cfi = mark.navigation(in: revision) else { return nil }
            return ["value": cfi + "|" + mark.id, "type": mark.type.rawValue, "color": mark.color, "style": mark.style, "own": "1"]
        }
        let ownIDs = Set(marks.map(\.id))
        let friendVisible = friendIdeas.compactMap { idea -> [String: String]? in
            guard !idea.own, idea.locationAvailable, !ownIDs.contains(idea.annotation.id),
                  let cfi = idea.annotation.navigation(in: revision) else { return nil }
            return ["value": cfi + "|" + idea.annotation.id, "type": "note", "color": "#9ca3af", "style": "dashed", "own": "0"]
        }
        visible.append(contentsOf: friendVisible)
        if marksView !== view || requestedMarks != visible {
            marksView = view
            requestedMarks = visible
            let requestID = UUID()
            marksRequestID = requestID
            let host = curlHost
            host?.setAnnotationsUpdating(true)
            view.callAsyncJavaScript(
                "return await window.bookdockReader.marks(marks)",
                arguments: ["marks": visible], in: nil, in: .page
            ) { [weak self, weak view, weak host] result in
                guard let self, let view, self.view === view, self.marksRequestID == requestID else { return }
                if case .failure = result { self.requestedMarks = nil }
                host?.setAnnotationsUpdating(false)
            }
        }
        let bookmarks = marks.compactMap { mark -> [String: String]? in
            guard mark.type == .bookmark, let cfi = mark.navigation(in: revision) else { return nil }
            return ["id": mark.id, "cfiRange": cfi]
        }
        command("bookmarks", bookmarks)
    }

    func search(_ query: String) {
        guard ready, !query.isEmpty else { return }
        struct Query: Encodable { let query: String; let generation: Int }
        clearSearch(cancelWork: false)
        searching = true
        command("search", Query(query: query, generation: searchGeneration))
    }

    func jumpToSearchMatch(_ match: SearchMatch, recordHistory: Bool = true) async -> Bool {
        guard ready, let view else { return false }
        let generation = searchGeneration
        let result = try? await view.callAsyncJavaScript(
            "return await window.bookdockReader.searchMatch(cfi, recordHistory)",
            arguments: ["cfi": match.cfi, "recordHistory": recordHistory], in: nil, contentWorld: .page
        )
        return generation == searchGeneration && (result as? Bool == true)
    }

    func restoreSyncedPosition(_ progress: ReaderProgress, revisionID: String, requestedAt: Double) async -> Bool {
        guard ready, let view else { return false }
        let cfi = progress.positionAnchor?.revisionId == progress.progressRevisionId ? progress.positionAnchor?.cfi : nil
        let candidates = [cfi, progress.cfi, progress.contentCfi]
        let target = progress.locationAvailable == false
            ? progress.fallbackCFI(for: revisionID) ?? ""
            : candidates.compactMap { $0 }.first { $0.hasPrefix("epubcfi(") } ?? ""
        let fraction = progress.locationAvailable == false ? nil : (progress.fraction ?? progress.percent.map { $0 / 100 })
        let result: Any? = try? await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Any, Error>) in
            view.callAsyncJavaScript(
                "return await window.bookdockReader.restoreSyncedPosition(cfi, fraction, requestedAt)",
                arguments: ["cfi": target, "fraction": fraction as Any? ?? NSNull(), "requestedAt": requestedAt],
                in: nil, in: .page, completionHandler: { continuation.resume(with: $0) }
            )
        }
        return self.view === view && result as? Bool == true
    }

    func clearSearch(cancelWork: Bool = true) {
        searchGeneration += 1
        matches = []
        searchMatchIDs = []
        searching = false
        searchProgress = nil
        searchFailed = false
        searchTruncated = false
        if cancelWork { command("clearSearch", searchGeneration) }
    }

    func jumpToReplacement(href: String, textOffset: Int?, replacement: String?) {
        guard ready, let view else { return }
        var args: [String: Any] = ["href": href]
        args["textOffset"] = textOffset ?? NSNull()
        args["replacement"] = replacement ?? NSNull()
        Task { @MainActor in
            _ = try? await view.callAsyncJavaScript(
                "return await window.bookdockReader.jumpToReplacement(href, textOffset, replacement)",
                arguments: args,
                in: nil,
                contentWorld: .page
            )
        }
    }

    func countReplacementMatches(rules: [[String: Any]]) async -> BookDockServer.PublicationReplacementCountResult? {
        guard ready, let view else { return nil }
        guard let raw = try? await view.callAsyncJavaScript(
            "return await window.bookdockReader.countReplacements(rules)",
            arguments: ["rules": rules],
            in: nil,
            contentWorld: .page
        ) as? [String: Any] else {
            return nil
        }
        let complete = (raw["complete"] as? Bool) ?? false
        let rawCounts = raw["counts"] as? [String: Any] ?? [:]
        var counts: [String: Int] = [:]
        for (id, value) in rawCounts {
            if let intVal = value as? Int {
                counts[id] = intVal
            } else if let numVal = value as? NSNumber {
                counts[id] = numVal.intValue
            }
        }
        return BookDockServer.PublicationReplacementCountResult(counts: counts, complete: complete)
    }

}

private final class ReaderWKWebView: WKWebView {
    private var lastOrientationIsLandscape: Bool?
    private var lockedSafeAreaInsets: UIEdgeInsets = .zero
    private var appliedSafeAreaInsets: UIEdgeInsets?

    override func didMoveToWindow() {
        super.didMoveToWindow()
        updateLockedSafeAreaInsets(force: false)
    }

    override func safeAreaInsetsDidChange() {
        super.safeAreaInsetsDidChange()
        updateLockedSafeAreaInsets(force: false)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        updateLockedSafeAreaInsets(force: false)
    }

    func applySafeAreaCSS(force: Bool) {
        updateLockedSafeAreaInsets(force: force)
    }

    private func updateLockedSafeAreaInsets(force: Bool) {
        guard window != nil, bounds.width > 0, bounds.height > 0 else { return }
        let isLandscape = bounds.width > bounds.height
        if lastOrientationIsLandscape != isLandscape {
            lastOrientationIsLandscape = isLandscape
            lockedSafeAreaInsets = .zero
        }
        let raw = window?.safeAreaInsets ?? safeAreaInsets
        lockedSafeAreaInsets = UIEdgeInsets(
            top: max(lockedSafeAreaInsets.top, raw.top),
            left: max(lockedSafeAreaInsets.left, raw.left),
            bottom: max(lockedSafeAreaInsets.bottom, raw.bottom),
            right: max(lockedSafeAreaInsets.right, raw.right)
        )
        guard force || appliedSafeAreaInsets != lockedSafeAreaInsets else { return }
        appliedSafeAreaInsets = lockedSafeAreaInsets
        let insets = lockedSafeAreaInsets
        let script = """
        (() => {
          const root = document.documentElement.style;
          root.setProperty('--bd-safe-area-top', '\(insets.top)px');
          root.setProperty('--bd-safe-area-right', '\(insets.right)px');
          root.setProperty('--bd-safe-area-bottom', '\(insets.bottom)px');
          root.setProperty('--bd-safe-area-left', '\(insets.left)px');
          document.querySelector('foliate-view')?.renderer?.render?.();
        })();
        """
        evaluateJavaScript(script)
    }

    override func canPerformAction(_ action: Selector, withSender sender: Any?) -> Bool {
        false
    }

    override func buildMenu(with builder: any UIMenuBuilder) {
        super.buildMenu(with: builder)
        guard builder.system == .context else { return }
        builder.remove(menu: .standardEdit)
        builder.remove(menu: .lookup)
        builder.remove(menu: .share)
        builder.remove(menu: .replace)
        builder.remove(menu: .textStyle)
        builder.remove(menu: .spelling)
        builder.remove(menu: .speech)
        builder.remove(menu: .format)
    }
}

@MainActor
enum ReaderWebViewWarmup {
    private(set) static var websiteDataStore: WKWebsiteDataStore = .nonPersistent()
    private static var standbyWebView: WKWebView?
    private static var memoryWarningObserver: NSObjectProtocol?

    static func prewarm() {
        PublicationReader.prewarmContentRuleList()
        if memoryWarningObserver == nil {
            memoryWarningObserver = NotificationCenter.default.addObserver(
                forName: UIApplication.didReceiveMemoryWarningNotification,
                object: nil,
                queue: .main
            ) { _ in
                Task { @MainActor in
                    releaseStandby()
                    PublicationReader.releaseResident()
                }
            }
        }
        guard standbyWebView == nil else { return }
        let config = WKWebViewConfiguration()
        config.websiteDataStore = websiteDataStore
        let webView = WKWebView(frame: CGRect(x: 0, y: 0, width: 1, height: 1), configuration: config)
        webView.loadHTMLString("<!doctype html><html><body></body></html>", baseURL: nil)
        standbyWebView = webView
    }

    static func releaseStandby() {
        standbyWebView?.stopLoading()
        standbyWebView = nil
    }

    static func resetSession() {
        releaseStandby()
        PublicationReader.releaseResident()
        websiteDataStore = .nonPersistent()
    }
}

struct PublicationReader: UIViewRepresentable {
    enum TapZone: String {
        case left, center, right
    }

    let publication: ReadingPublication
    let controls: ReaderControls
    let appearance: ReaderAppearance
    let progress: ReaderProgress?
    let pendingPosition: String?
    let theme: ReaderTheme?
    let server: BookDockServer?
    let onFailure: (String) -> Void
    var onContentProcessTerminated: (() -> Void)? = nil
    var onTapZone: ((TapZone) -> Void)? = nil
    var onNavigationFailure: (() -> Void)? = nil
    var onInlineMediaFailure: (() -> Void)? = nil
    var onPlayMedia: ((AVPlayerItem) -> Void)? = nil
    var onOpenImage: ((ReaderPublicationImage) -> Void)? = nil
    var onEndOfBookAction: ((String) -> Void)? = nil
    var active = true
    var replacementRules: [ReaderReplacementRule]? = nil
    var readingWordsPerMinute: Double? = nil
    var reduceMotion = false
    var chromeVisible = false
    var displayedProgressVersion: Int? = nil

    @MainActor
    final class Coordinator {
        var session: Bridge?
    }

    func makeCoordinator() -> Coordinator { Coordinator() }

    private struct Resident {
        let view: WKWebView
        let coordinator: Bridge
        let snapshot: ReaderControls
        let progressVersion: Int?
    }

    private static var resident: Resident?
    private static var residentExpiry: Task<Void, Never>?
    private static var closingPublicationID: UUID?

    static func allowParkingOnClose(_ id: UUID) {
        closingPublicationID = id
    }

    static func releaseResident() {
        residentExpiry?.cancel()
        residentExpiry = nil
        closingPublicationID = nil
        guard let old = resident else { return }
        resident = nil
        dismantleWebView(old.view, coordinator: old.coordinator)
    }

    private func takeResident() -> Resident? {
        guard let candidate = Self.resident else { return nil }
        let previous = candidate.coordinator.reader
        guard let position = candidate.snapshot.position?.cfi,
              previous.publication.positionKey == publication.positionKey,
              previous.publication.input == publication.input,
              previous.publication.manifest?.data == publication.manifest?.data,
              previous.publication.usingDownload == publication.usingDownload,
              previous.publication.cacheGeneration == publication.cacheGeneration,
              previous.publication.title == publication.title,
              previous.publication.tocRule == publication.tocRule,
              previous.publication.ideaLibraryID == publication.ideaLibraryID,
              previous.publication.ideaListingID == publication.ideaListingID,
              previous.server === server,
              candidate.coordinator.appearanceAccount == server?.account,
              candidate.coordinator.chineseConversion == controls.chineseConversion,
              candidate.snapshot.cleanReading == controls.cleanReading,
              (previous.replacementRules ?? previous.publication.replacements) == (replacementRules ?? publication.replacements),
              publication.startAnchor == nil,
              UserDefaults.standard.string(forKey: publication.positionKey) == position,
              canReusePosition(position, previousVersion: candidate.progressVersion) else {
            Self.releaseResident()
            return nil
        }
        Self.resident = nil
        Self.residentExpiry?.cancel()
        Self.residentExpiry = nil
        return candidate
    }

    private func canReusePosition(_ cfi: String, previousVersion: Int?) -> Bool {
        if let pendingPosition { return pendingPosition == cfi }
        guard let progress else { return true }
        let anchored = progress.positionAnchor?.revisionId == progress.progressRevisionId ? progress.positionAnchor?.cfi : nil
        let incoming = progress.locationAvailable == false
            ? progress.fallbackCFI(for: publication.content.revisionID)
            : [anchored, progress.cfi, progress.contentCfi].compactMap { $0 }.first { $0.hasPrefix("epubcfi(") }
        if incoming == cfi { return true }
        if let updatedAt = progress.updatedAt, let previousVersion { return updatedAt <= previousVersion }
        return false
    }

    private static var cachedContentRuleList: WKContentRuleList?

    static func prewarmContentRuleList() {
        loadContentRuleList { _, _ in }
    }

    private static func loadContentRuleList(completion: @escaping (WKContentRuleList?, Error?) -> Void) {
        if let cached = cachedContentRuleList {
            completion(cached, nil)
            return
        }
        let identifier = "BookDockPublicationNetwork-v1"
        WKContentRuleListStore.default().lookUpContentRuleList(forIdentifier: identifier) { existing, _ in
            if let existing {
                cachedContentRuleList = existing
                completion(existing, nil)
                return
            }
            WKContentRuleListStore.default().compileContentRuleList(
                forIdentifier: identifier,
                encodedContentRuleList: #"""
                [
                  {"trigger":{"url-filter":"^https?:"},"action":{"type":"block"}},
                  {"trigger":{"url-filter":"^wss?:"},"action":{"type":"block"}},
                  {"trigger":{"url-filter":"^ftp:"},"action":{"type":"block"}}
                ]
                """#
            ) { compiled, error in
                if let compiled { cachedContentRuleList = compiled }
                completion(compiled, error)
            }
        }
    }

    func makeUIView(context: Context) -> ReaderContainerView {
        let reuse = takeResident()
        let coordinator = reuse?.coordinator ?? Bridge(reader: self)
        context.coordinator.session = coordinator
        coordinator.reader = self
        let webView = reuse?.view ?? makeWebView(coordinator: coordinator)
        let container = ReaderContainerView(webView: webView)
        let curlHost = coordinator.curlHost
        curlHost.isReduceMotion = reduceMotion
        curlHost.isChromeVisible = chromeVisible
        curlHost.isActive = active
        curlHost.attach(to: container, controls: controls)
        controls.curlHost = curlHost
        if let reuse {
            controls.view = webView
            Task { @MainActor [weak coordinator, weak webView] in
                guard let coordinator, let webView, !coordinator.closed, !coordinator.parked,
                      coordinator.reader.controls === controls, controls.view === webView else { return }
                coordinator.restore(reuse.snapshot)
            }
        }
        return container
    }

    private func makeWebView(coordinator: Bridge) -> WKWebView {
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = ReaderWebViewWarmup.websiteDataStore
        configuration.allowsInlineMediaPlayback = true
        configuration.mediaTypesRequiringUserActionForPlayback = []
        configuration.setURLSchemeHandler(coordinator, forURLScheme: "bookdock-reader")
        configuration.userContentController.addScriptMessageHandler(coordinator, contentWorld: .page, name: "reader")

        struct Input: Encodable {
            let conversion: DeviceBook?
            let title: String
            let format: String
            let position: String
            let appearance: ReaderAppearance
            let progress: ReaderProgress?
            let theme: ReaderTheme?
            let validatingImport: Bool
            let fileName: String?
            let normalizeTitle: Bool
            let online: Bool
            let isPad: Bool
            let serverSearch: Bool
            let searchHistory: [String]
            let revisionId: String
            let labels: [String: String]
            let playMediaLabel: String
            let retryMediaLabel: String
            let fullscreenMediaLabel: String
            let chapterRemainingTimeTemplate: String
            let wordsPerMinute: Double?
            let chineseConversion: ReaderControls.ChineseConversion
            let cleanReading: Bool
            let active: Bool
            let tocRule: DeviceTocSelection?
            let replacements: [ReaderReplacementRule]
            let conversionOnly: Bool
            let wordCountOnly: Bool
            let localArchiveSize: Int?
        }
        let serverSearch = !publication.usingDownload && (try? server?.readingScope(publication.content)) != nil
        let localArchiveSize: Int? = (publication.manifest == nil && publication.conversion == nil)
            ? (try? publication.input?.resourceValues(forKeys: [.fileSizeKey]).fileSize)
            : nil
        let labels: [String: String] = [
            "note": bookDockText("注释"),
            "footnote": bookDockText("脚注"),
            "endnote": bookDockText("尾注"),
            "biblioentry": bookDockText("参考文献"),
            "definition": bookDockText("释义"),
            "copy": bookDockText("复制"),
            "copied": bookDockText("已复制"),
            "jump": bookDockText("跳转"),
            "back": bookDockText("返回"),
            "close": bookDockText("关闭"),
        ]
        let input = Input(conversion: publication.conversion, title: publication.title, format: publication.format,
                          position: pendingPosition ?? UserDefaults.standard.string(forKey: publication.positionKey) ?? "",
                          appearance: appearance, progress: pendingPosition == nil ? progress : nil, theme: theme,
                          validatingImport: coordinator.importDirectory != nil, fileName: coordinator.importFileName,
                          normalizeTitle: publication.normalizeTitle, online: publication.manifest != nil,
                          isPad: UIDevice.current.userInterfaceIdiom == .pad,
                          serverSearch: serverSearch,
                          searchHistory: UserDefaults.standard.stringArray(forKey: publication.searchHistoryKey) ?? [],
                          revisionId: publication.content.revisionID,
                          labels: labels,
                          playMediaLabel: bookDockText("播放媒体"),
                          retryMediaLabel: bookDockText("重试"),
                          fullscreenMediaLabel: bookDockText("全屏播放"),
                          chapterRemainingTimeTemplate: bookDockText("剩 {minutes} 分钟"),
                          wordsPerMinute: readingWordsPerMinute,
                          chineseConversion: coordinator.importDirectory == nil ? controls.chineseConversion : .off,
                          cleanReading: coordinator.importDirectory == nil ? controls.cleanReading : false,
                          active: active,
                          tocRule: publication.tocRule,
                          replacements: (replacementRules ?? publication.replacements).filter {
                              $0.matchType != "point" || $0.locationAvailable != false
                          },
                          conversionOnly: publication.conversionOnly,
                          wordCountOnly: publication.wordCountOnly,
                          localArchiveSize: localArchiveSize)
        configuration.userContentController.addUserScript(WKUserScript(
            source: """
            if (typeof Object.groupBy !== 'function') {
              Object.groupBy = function (items, callbackFn) {
                const obj = Object.create(null);
                let i = 0;
                for (const item of items) {
                  const key = callbackFn(item, i++);
                  if (!(key in obj)) obj[key] = [];
                  obj[key].push(item);
                }
                return obj;
              };
            }
            if (typeof Map.groupBy !== 'function') {
              Map.groupBy = function (items, callbackFn) {
                const map = new Map();
                let i = 0;
                for (const item of items) {
                  const key = callbackFn(item, i++);
                  const list = map.get(key);
                  if (list) list.push(item);
                  else map.set(key, [item]);
                }
                return map;
              };
            }
            if (typeof Promise.withResolvers !== 'function') {
              Promise.withResolvers = function () {
                let resolve, reject;
                const promise = new Promise((res, rej) => { resolve = res; reject = rej; });
                return { promise, resolve, reject };
              };
            }
            """,
            injectionTime: .atDocumentStart, forMainFrameOnly: true
        ))
        if let data = try? JSONEncoder().encode(input), let json = String(data: data, encoding: .utf8) {
            configuration.userContentController.addUserScript(WKUserScript(
                source: "window.publicationInput = \(json)",
                injectionTime: .atDocumentStart, forMainFrameOnly: true
            ))
        }
        let frame = coordinator.importDirectory == nil ? .zero : CGRect(x: 0, y: 0, width: 390, height: 844)
        let view = ReaderWKWebView(frame: frame, configuration: configuration)
        view.isOpaque = false
        view.backgroundColor = .clear
        view.scrollView.backgroundColor = .clear
        view.scrollView.contentInsetAdjustmentBehavior = .never
        let pinch = UIPinchGestureRecognizer(target: coordinator, action: #selector(Bridge.zoomFixedLayout(_:)))
        pinch.delegate = coordinator
        view.addGestureRecognizer(pinch)
        view.scrollView.pinchGestureRecognizer?.require(toFail: pinch)
        view.navigationDelegate = coordinator
        controls.view = view
        Self.loadContentRuleList { [weak view, weak coordinator] rules, error in
            guard let view, let coordinator, !coordinator.closed else { return }
            guard let rules else {
                coordinator.fail(error?.localizedDescription)
                return
            }
            view.configuration.userContentController.add(rules)
            view.load(URLRequest(url: URL(string: "bookdock-reader://reader/reader.html")!))
        }
        return view
    }

    func updateUIView(_ uiView: ReaderContainerView, context: Context) {
        guard let coordinator = context.coordinator.session else { return }
        coordinator.reader = self
        let curlHost = coordinator.curlHost
        let becameInactive = curlHost.isActive && !active
        let openedChrome = !curlHost.isChromeVisible && chromeVisible
        curlHost.isReduceMotion = reduceMotion
        curlHost.isChromeVisible = chromeVisible
        curlHost.isActive = active
        if becameInactive || openedChrome {
            curlHost.cancelActiveTurn()
        }
        coordinator.syncCurlMode()
        curlHost.schedulePrewarm()
    }

    static func dismantleUIView(_ container: ReaderContainerView, coordinator host: Coordinator) {
        guard let coordinator = host.session else { return }
        host.session = nil
        coordinator.curlHost.detach()
        if coordinator.reader.controls.curlHost === coordinator.curlHost {
            coordinator.reader.controls.curlHost = nil
        }
        let view = container.webView
        if closingPublicationID == coordinator.reader.publication.id {
            closingPublicationID = nil
            if coordinator.canPark {
                releaseResident()
                ReaderWebViewWarmup.releaseStandby()
                let reader = coordinator.reader
                coordinator.park(view)
                resident = Resident(view: view, coordinator: coordinator,
                                    snapshot: reader.controls, progressVersion: reader.displayedProgressVersion)
                residentExpiry = Task {
                    do { try await Task.sleep(for: .seconds(300)) } catch { return }
                    releaseResident()
                }
                return
            }
        }
        dismantleWebView(view, coordinator: coordinator)
    }

    private static func dismantleWebView(_ view: WKWebView, coordinator: Bridge) {
        coordinator.closed = true
        coordinator.cancelEntryRequests()
        coordinator.searchRequest?.cancel()
        if coordinator.reader.controls.view === view {
            coordinator.reader.controls.speech.stop()
            coordinator.reader.controls.view = nil
        }
        view.stopLoading()
        view.configuration.userContentController.removeScriptMessageHandler(forName: "reader", contentWorld: .page)
    }

    static func validateImport(_ staged: DevicePublicationImport, normalizeTitle: Bool) async throws -> DeviceBookMetadata {
        let reader = PublicationReader(publication: staged.validationPublication(normalizeTitle: normalizeTitle), controls: ReaderControls(),
            appearance: ReaderAppearance(), progress: nil, pendingPosition: nil, theme: nil, server: nil, onFailure: { _ in })
        let coordinator = Bridge(reader: reader, importDirectory: staged.directory, importFileName: staged.book.fileName)
        let view = reader.makeWebView(coordinator: coordinator)
        defer { dismantleWebView(view, coordinator: coordinator) }
        let timeout = Task { @MainActor in
            do {
                try await Task.sleep(nanoseconds: 180_000_000_000)
                coordinator.finishValidation(.failure(URLError(.timedOut)))
            } catch {}
        }
        defer { timeout.cancel() }
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                coordinator.validation = continuation
                if Task.isCancelled { coordinator.finishValidation(.failure(CancellationError())) }
            }
        } onCancel: {
            Task { @MainActor in coordinator.finishValidation(.failure(CancellationError())) }
        }
    }

    final class Bridge: NSObject, WKURLSchemeHandler, WKScriptMessageHandlerWithReply, WKNavigationDelegate, UIGestureRecognizerDelegate {
        var reader: PublicationReader
        let importDirectory: URL?
        let importFileName: String?
        let curlHost = PageCurlHostController()
        private var lastEffectiveCurl = false

        func syncCurlMode() {
            let controls = reader.controls
            guard controls.ready else { return }
            let requested = controls.layout?.values["pageCurlEnabled"] as? Bool == true
                && controls.layout?.scrolling == false && !curlHost.isReduceMotion
            curlHost.setEnabled(requested)
            let effective = requested && curlHost.isAvailable
            if effective != lastEffectiveCurl {
                lastEffectiveCurl = effective
                controls.setNativeCurl(effective)
            }
        }
        fileprivate let chineseConversion: ReaderControls.ChineseConversion
        fileprivate let appearanceAccount: ServerAccount?
        var validation: CheckedContinuation<DeviceBookMetadata, any Error>?
        var closed = false
        private(set) var parked = false
        private var attachment = UUID()
        private var ready = false
        private var written: [String: Int] = [:]
        private var entryRequests: [ObjectIdentifier: Task<Void, Never>] = [:]
        var searchRequest: Task<Void, Never>?
        private let log = BookDockLog.reader

        init(reader: PublicationReader, importDirectory: URL? = nil, importFileName: String? = nil) {
            self.reader = reader
            self.importDirectory = importDirectory
            self.importFileName = importFileName
            chineseConversion = reader.controls.chineseConversion
            appearanceAccount = reader.server?.account
        }

        var canPark: Bool {
            let publication = reader.publication
            let size = publication.manifest?.size
                ?? (try? publication.input?.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0
            return publication.format == "epub" && size >= 32 * 1024 * 1024
                && publication.temporaryDirectory == nil && publication.conversion == nil
                && reader.controls.ready && reader.controls.position != nil && !reader.controls.sectionLoading
                && !reader.controls.navigationActive && !reader.controls.footnoteOpen
                && entryRequests.isEmpty && !reader.controls.searching
                && reader.server?.account == appearanceAccount
        }

        func park(_ view: WKWebView) {
            let controls = reader.controls
            controls.stopAutoReading()
            controls.speech.stop()
            controls.stopMediaOverlay()
            controls.clearSelection()
            controls.dismissIdeaPopover()
            controls.clearSearch()
            controls.command("setPrefetchActive", false)
            parked = true
            attachment = UUID()
            cancelEntryRequests()
            searchRequest?.cancel()
            controls.view = nil
            view.removeFromSuperview()
            // The retained scheme handler must not keep the previous SwiftUI screen alive.
            reader = PublicationReader(publication: reader.publication, controls: ReaderControls(),
                                       appearance: reader.appearance, progress: nil, pendingPosition: nil,
                                       theme: nil, server: reader.server, onFailure: { _ in },
                                       replacementRules: reader.replacementRules)
        }

        func restore(_ previous: ReaderControls) {
            let controls = reader.controls
            (controls.view as? ReaderWKWebView)?.applySafeAreaCSS(force: true)
            controls.chapters = previous.chapters
            controls.layout = previous.layout
            controls.horizontalPaddingLimit = previous.horizontalPaddingLimit
            controls.position = previous.position
            controls.currentChapterHref = previous.currentChapterHref
            controls.atBookEnd = previous.atBookEnd
            controls.inLastSection = previous.inLastSection
            controls.bookmarkState = previous.bookmarkState
            controls.mediaOverlayAvailable = previous.mediaOverlayAvailable
            controls.searchHistory = UserDefaults.standard.stringArray(forKey: reader.publication.searchHistoryKey) ?? []
            controls.view?.tintColor = controls.layout?.selectionTintColor
            controls.ready = true
            parked = false
            syncCurlMode()
            curlHost.schedulePrewarm()
        }

        func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
            !closed && ready && reader.controls.layout?.values["fixed"] as? Bool == true
        }

        @objc func zoomFixedLayout(_ gesture: UIPinchGestureRecognizer) {
            let action: String
            switch gesture.state {
            case .began, .changed: action = "preview"
            case .ended: action = "commit"
            case .cancelled, .failed: action = "cancel"
            default: return
            }
            (gesture.view as? WKWebView)?.callAsyncJavaScript(
                "window.bookdockReader?.fixedLayoutZoom(action, scale)",
                arguments: ["action": action, "scale": gesture.scale], in: nil, in: .page,
                completionHandler: nil
            )
        }

        func finishValidation(_ result: Result<DeviceBookMetadata, any Error>) {
            let continuation = validation
            validation = nil
            continuation?.resume(with: result)
        }

        func fail(_ message: String? = nil) {
            if let message { log.error("Publication failed: \(message, privacy: .private)") }
            if importDirectory != nil {
                finishValidation(.failure(PublicationError.invalid))
            } else if !closed {
                curlHost.cancelActiveTurn()
                reader.controls.ready = false
                reader.controls.coverLoading = false
                reader.controls.sectionLoading = false
                reader.controls.jumping = false
                let detail = message?.trimmingCharacters(in: .whitespacesAndNewlines)
                reader.onFailure(detail?.isEmpty == false ? detail! : PublicationError.invalid.localizedDescription)
            }
        }

        func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
            if parked, PublicationReader.resident?.coordinator === self {
                PublicationReader.releaseResident()
                return
            }
            curlHost.cancelActiveTurn()
            if !closed, let recover = reader.onContentProcessTerminated {
                recover()
                return
            }
            fail("WebContent process terminated")
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            (webView as? ReaderWKWebView)?.applySafeAreaCSS(force: true)
        }

        func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
            fail(error.localizedDescription)
        }

        func webView(_ webView: WKWebView, decidePolicyFor navigation: WKNavigationAction,
                     decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
            let url = navigation.request.url
            let main = navigation.targetFrame?.isMainFrame
            if main == true, url?.absoluteString == "bookdock-reader://reader/reader.html" {
                decisionHandler(.allow)
            } else if main == false, ["blob", "about"].contains(url?.scheme ?? "") {
                decisionHandler(.allow)
            } else {
                decisionHandler(.cancel)
            }
        }

        func webView(_ webView: WKWebView, start task: any WKURLSchemeTask) {
            guard !closed, !parked, let url = task.request.url, url.host == "reader",
                  let root = Bundle.main.resourceURL?.resolvingSymlinksInPath().standardizedFileURL else {
                task.didFailWithError(URLError(.badURL))
                return
            }
            let path = String(url.path.dropFirst())
            if path == "theme-resource", task.request.httpMethod == "GET",
               let query = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems,
               let kind = query.first(where: { $0.name == "kind" })?.value,
               let id = query.first(where: { $0.name == "id" })?.value {
                let cacheOnly = query.first(where: { $0.name == "cacheOnly" })?.value == "1"
                sendThemeResource(task, url: url, kind: kind, id: id, cacheOnly: cacheOnly)
                return
            }
            if let manifest = reader.publication.manifest, task.request.httpMethod == "GET" {
                if path == "publication-manifest" {
                    send(data: manifest.data, mime: "application/json", to: task, url: url)
                    return
                }
                if path == "publication-download",
                   manifest.size <= ReadingPublication.maxFileSize,
                   manifest.entries.contains(where: { $0.size > ServerPublicationManifest.Entry.entryLimit && !$0.isMedia }) {
                    sendDownloadedArchive(task, url: url)
                    return
                }
                if path == "publication-range",
                   manifest.entries.contains(where: { $0.size > ServerPublicationManifest.Entry.entryLimit && !$0.isMedia }),
                   let query = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems,
                   let offset = query.first(where: { $0.name == "offset" })?.value.flatMap(Int.init),
                   let length = query.first(where: { $0.name == "length" })?.value.flatMap(Int.init),
                   offset >= 0, offset < manifest.size, length > 0,
                   length <= min(1024 * 1024, manifest.size - offset) {
                    requestResource(task, url: url) { server, content in
                        let data = try await server.publicationRange(content: content, offset: offset, length: length, size: manifest.size)
                        return (data, "application/octet-stream")
                    }
                    return
                }
                if path == "publication-entry",
                   let query = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems,
                   let index = query.first(where: { $0.name == "index" })?.value.flatMap(Int.init),
                   manifest.entries.indices.contains(index) {
                    let entry = manifest.entries[index]
                    let prefetch = query.contains { $0.name == "prefetch" && $0.value == "1" }
                    if !prefetch || entry.size <= 256 * 1024 {
                        let generation = reader.publication.cacheGeneration
                        requestResource(task, url: url) { server, content in
                            try await server.publicationEntry(entry, content: content, cacheGeneration: generation, prefetch: prefetch)
                        }
                        return
                    }
                }
            } else if path == "publication-range",
                      task.request.httpMethod == "GET",
                      reader.publication.conversion == nil,
                      let input = reader.publication.input,
                      let query = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems,
                      let offset = query.first(where: { $0.name == "offset" })?.value.flatMap(Int.init),
                      let length = query.first(where: { $0.name == "length" })?.value.flatMap(Int.init) {
                let taskID = ObjectIdentifier(task)
                let maxSize = ReadingPublication.maxFileSize
                entryRequests[taskID] = Task { @MainActor [weak self] in
                    guard let self else { return }
                    defer { entryRequests.removeValue(forKey: taskID) }
                    do {
                        let data = try await Task.detached(priority: .userInitiated) {
                            let size = try input.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
                            guard size > 0, size <= maxSize,
                                  offset >= 0, offset < size, length > 0,
                                  length <= min(1024 * 1024, size - offset) else {
                                throw PublicationError.size
                            }
                            let handle = try FileHandle(forReadingFrom: input)
                            defer { try? handle.close() }
                            try handle.seek(toOffset: UInt64(offset))
                            return try handle.read(upToCount: length) ?? Data()
                        }.value
                        guard !closed, !Task.isCancelled else { return }
                        send(data: data, mime: "application/octet-stream", to: task, url: url)
                    } catch {
                        if !closed, !Task.isCancelled { task.didFailWithError(error) }
                    }
                }
                return
            }
            let file = root.appendingPathComponent(path).resolvingSymlinksInPath().standardizedFileURL
            let asset: URL
            let mime: String
            switch path {
            case "reader.html": asset = file; mime = "text/html"
            case "reader.js", "reader-core.js", "reader-highlight-worker.js", "reader-replacement-worker.js":
                asset = file; mime = "text/javascript"
            case "publication":
                guard let input = reader.publication.input else {
                    task.didFailWithError(URLError(.fileDoesNotExist))
                    return
                }
                asset = input
                mime = reader.publication.conversion == nil ? "application/epub+zip" : "text/plain"
            case _ where file.path.hasPrefix(root.path + "/foliate-js/") && file.pathExtension == "js":
                asset = file; mime = "text/javascript"
            default:
                task.didFailWithError(URLError(.fileDoesNotExist))
                return
            }

            let taskID = ObjectIdentifier(task)
            entryRequests[taskID] = Task { @MainActor [weak self] in
                guard let self else { return }
                defer { entryRequests.removeValue(forKey: taskID) }
                do {
                    let size = try await Task.detached(priority: .userInitiated) {
                        try asset.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
                    }.value
                    guard !closed, !Task.isCancelled else { return }
                    guard size > 0, size <= ReadingPublication.maxFileSize else { throw PublicationError.size }
                    if size <= 1024 * 1024 {
                        let data = try await Task.detached(priority: .userInitiated) {
                            try Data(contentsOf: asset)
                        }.value
                        guard !closed, !Task.isCancelled else { return }
                        task.didReceive(HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: [
                            "Content-Type": mime, "Content-Length": String(size), "Access-Control-Allow-Origin": "*"
                        ])!)
                        task.didReceive(data)
                        task.didFinish()
                        return
                    }
                    let handle = try FileHandle(forReadingFrom: asset)
                    defer { try? handle.close() }
                    task.didReceive(HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: [
                        "Content-Type": mime, "Content-Length": String(size), "Access-Control-Allow-Origin": "*"
                    ])!)
                    while !closed, !Task.isCancelled {
                        let chunk = try await Task.detached(priority: .userInitiated) {
                            try handle.read(upToCount: 512 * 1024)
                        }.value
                        guard let chunk, !chunk.isEmpty else { break }
                        guard !closed, !Task.isCancelled else { return }
                        task.didReceive(chunk)
                    }
                    if !closed, !Task.isCancelled { task.didFinish() }
                } catch {
                    if !closed, !Task.isCancelled { task.didFailWithError(error) }
                }
            }
        }

        private func send(data: Data, mime: String, to task: any WKURLSchemeTask, url: URL, status: Int = 200) {
            task.didReceive(HTTPURLResponse(url: url, statusCode: status, httpVersion: nil, headerFields: [
                "Content-Type": mime, "Content-Length": String(data.count), "Access-Control-Allow-Origin": "*",
                "Cache-Control": "no-store"
            ])!)
            if !data.isEmpty { task.didReceive(data) }
            task.didFinish()
        }

        private func requestResource(_ task: any WKURLSchemeTask, url: URL,
                                     load: @escaping @MainActor (BookDockServer, ReadingContent) async throws -> (Data, String)) {
            guard let server = reader.server else {
                task.didFailWithError(URLError(.userAuthenticationRequired))
                return
            }
            let id = ObjectIdentifier(task)
            entryRequests[id] = Task { @MainActor [weak self] in
                guard let self else { return }
                defer { entryRequests.removeValue(forKey: id) }
                do {
                    let (data, mime) = try await load(server, reader.publication.content)
                    guard !closed, !Task.isCancelled else { return }
                    send(data: data, mime: mime, to: task, url: url)
                } catch let error as ServerError {
                    guard !closed, !Task.isCancelled else { return }
                    if let status = error.httpStatus {
                        let payload = (try? JSONEncoder().encode(["code": error.code ?? ""])) ?? Data()
                        send(data: payload, mime: "application/json", to: task, url: url, status: status)
                        if status == 401 || status == 403 || error.code == "BOOK_NOT_FOUND"
                            || (error.code == "READER_REVISION_CHANGED" && !reader.controls.ready) {
                            reader.controls.ready = false
                            reader.onFailure(error.localizedDescription)
                            cancelEntryRequests()
                        }
                    } else {
                        task.didFailWithError(error)
                    }
                } catch {
                    if !closed, !Task.isCancelled { task.didFailWithError(error) }
                }
            }
        }

        func cancelEntryRequests() {
            for request in entryRequests.values { request.cancel() }
        }

        private func sendThemeResource(_ task: any WKURLSchemeTask, url: URL, kind: String, id: String, cacheOnly: Bool) {
            let taskID = ObjectIdentifier(task)
            entryRequests[taskID] = Task { @MainActor [weak self] in
                guard let self else { return }
                defer { entryRequests.removeValue(forKey: taskID) }
                do {
                    let asset: ReaderThemeResource
                    var accountResourceID = id
                    if kind == "font", id.hasPrefix("device-"),
                       let reference = try ReadingResources.fontEntries().first(where: { $0.id == id })?.accountResource {
                        guard reference.account == appearanceAccount else { throw ReaderServiceError.unavailable }
                        accountResourceID = reference.id
                    }
                    if kind == "image", let image = reader.controls.trialImages[id] {
                        asset = image
                    } else if kind == "font", let builtin = BuiltinReadingFont.catalog.first(where: { $0.id == id }) {
                        asset = try await builtin.resource(cacheOnly: cacheOnly)
                        guard !closed, !Task.isCancelled else { return }
                    } else if accountResourceID.hasPrefix("device-") {
                        asset = try await Task.detached(priority: .userInitiated) {
                            try ReadingResources.resource(kind: kind, id: id)
                        }.value
                        guard !closed, !Task.isCancelled else { return }
                    } else if let server = reader.server, let appearanceAccount, server.account == appearanceAccount {
                        asset = try await server.readerThemeResource(
                            kind: kind, id: accountResourceID, offline: cacheOnly)
                        guard !closed, !Task.isCancelled, reader.server === server, server.account == appearanceAccount else {
                            return
                        }
                    } else {
                        throw ReaderServiceError.unavailable
                    }
                    send(data: asset.data, mime: asset.mime, to: task, url: url)
                } catch {
                    guard !closed, !Task.isCancelled else { return }
                    send(data: Data(), mime: "application/octet-stream", to: task, url: url, status: 404)
                }
            }
        }

        private func sendDownloadedArchive(_ task: any WKURLSchemeTask, url: URL) {
            guard let server = reader.server else { task.didFailWithError(URLError(.userAuthenticationRequired)); return }
            let id = ObjectIdentifier(task)
            entryRequests[id] = Task { @MainActor [weak self] in
                guard let self else { return }
                defer { entryRequests.removeValue(forKey: id) }
                do {
                    let file = try await server.downloadPublicationFile(content: reader.publication.content)
                    defer { try? FileManager.default.removeItem(at: file) }
                    guard !closed, !Task.isCancelled else { return }
                    let handle = try FileHandle(forReadingFrom: file)
                    defer { try? handle.close() }
                    let size = try handle.seekToEnd()
                    try handle.seek(toOffset: 0)
                    task.didReceive(HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: [
                        "Content-Type": "application/epub+zip", "Content-Length": String(size),
                        "Access-Control-Allow-Origin": "*", "Cache-Control": "no-store"
                    ])!)
                    while !closed, !Task.isCancelled,
                          let data = try handle.read(upToCount: 512 * 1024), !data.isEmpty {
                        task.didReceive(data)
                        await Task.yield()
                    }
                    if !closed, !Task.isCancelled { task.didFinish() }
                } catch {
                    if !closed, !Task.isCancelled { task.didFailWithError(error) }
                }
            }
        }

        func webView(_ webView: WKWebView, stop task: any WKURLSchemeTask) {
            entryRequests.removeValue(forKey: ObjectIdentifier(task))?.cancel()
        }

        func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage,
                                   replyHandler: @escaping (Any?, String?) -> Void) {
            guard !closed, !parked, message.webView === reader.controls.view, message.frameInfo.isMainFrame,
                  chineseConversion == reader.controls.chineseConversion,
                  message.frameInfo.request.url?.absoluteString == "bookdock-reader://reader/reader.html",
                  let body = message.body as? [String: Any], let type = body["type"] as? String else {
                replyHandler(nil, "Invalid reader message")
                return
            }
            if type == "theme-resource", let kind = body["kind"] as? String, let id = body["id"] as? String {
                let attachment = self.attachment
                Task { @MainActor in
                    do {
                        guard !closed, self.attachment == attachment else { throw CancellationError() }
                        let cacheOnly = body["cacheOnly"] as? Bool == true
                        let asset: ReaderThemeResource
                        var accountResourceID = id
                        if kind == "font", id.hasPrefix("device-"),
                           let reference = try ReadingResources.fontEntries().first(where: { $0.id == id })?.accountResource {
                            guard reference.account == appearanceAccount else { throw ReaderServiceError.unavailable }
                            accountResourceID = reference.id
                        }
                        if kind == "image", let image = reader.controls.trialImages[id] {
                            asset = image
                        } else if kind == "font", let builtin = BuiltinReadingFont.catalog.first(where: { $0.id == id }) {
                            asset = try await builtin.resource(cacheOnly: cacheOnly)
                            guard !closed else { throw ReaderServiceError.unavailable }
                        } else if accountResourceID.hasPrefix("device-") {
                            asset = try ReadingResources.resource(kind: kind, id: id)
                        } else if let server = reader.server, let appearanceAccount, server.account == appearanceAccount {
                            asset = try await server.readerThemeResource(
                                kind: kind, id: accountResourceID, offline: cacheOnly)
                            guard !closed, reader.server === server, server.account == appearanceAccount else {
                                throw ReaderServiceError.unavailable
                            }
                        } else { throw ReaderServiceError.unavailable }
                        guard !closed, self.attachment == attachment else { throw CancellationError() }
                        replyHandler(["mime": asset.mime, "base64": asset.data.base64EncodedString()], nil)
                    } catch {
                        replyHandler(nil, "Theme resource unavailable")
                    }
                }
                return
            }
            if type == "curl-auto-turn" {
                let rawDirection = (body["direction"] as? String) ?? "next"
                let direction = PageCurlHostController.TurnDirection(rawValue: rawDirection) ?? .next
                let accepted = curlHost.performAnimatedTurn(direction: direction) { handled in
                    replyHandler(handled, nil)
                }
                if !accepted { replyHandler(false, nil) }
                return
            }
            if type == "cancel-publication-search",
               body["generation"] as? Int == reader.controls.searchGeneration {
                searchRequest?.cancel()
                replyHandler(nil, nil)
                return
            }
            if type == "search-publication", ready, !reader.publication.usingDownload, let server = reader.server,
               let generation = body["generation"] as? Int, generation == reader.controls.searchGeneration,
               let webView = message.webView,
               (try? server.readingScope(reader.publication.content)) != nil,
               let parameters = body["parameters"] as? [String: Any] {
                searchRequest?.cancel()
                searchRequest = Task { @MainActor in
                    do {
                        let streamed = try await server.searchPublication(
                            content: reader.publication.content, parameters: parameters
                        ) { line in
                            guard !self.closed, generation == self.reader.controls.searchGeneration else {
                                throw CancellationError()
                            }
                            _ = try await webView.callAsyncJavaScript(
                                "return await window.bookdockReader.receiveSearchEvent(line, generation)",
                                arguments: ["line": line, "generation": generation],
                                in: nil, contentWorld: .page
                            )
                        }
                        guard !closed, !Task.isCancelled else { throw CancellationError() }
                        replyHandler(streamed, nil)
                    } catch {
                        replyHandler(nil, "Publication search failed")
                    }
                }
                return
            }
            do {
                switch type {
                case "chunk": try receiveChunk(body)
                case "validated":
                    guard importDirectory != nil, let values = body["metadata"],
                          JSONSerialization.isValidJSONObject(values) else { throw PublicationError.invalid }
                    let data = try JSONSerialization.data(withJSONObject: values)
                    guard data.count <= 256 * 1024 else { throw PublicationError.size }
                    let metadata = try JSONDecoder().decode(DeviceBookMetadata.self, from: data)
                    ready = true
                    finishValidation(.success(metadata))
                case "ready":
                    guard !ready, importDirectory == nil else { throw PublicationError.invalid }
                    ready = true
                    reader.controls.chapters = (body["chapters"] as? [[String: Any]] ?? []).compactMap { entry in
                        guard let title = entry["title"] as? String, let href = entry["href"] as? String else { return nil }
                        let depth = (entry["depth"] as? Int) ?? (entry["depth"] as? NSNumber)?.intValue ?? 0
                        return ReaderControls.Chapter(title: title, href: href, depth: max(0, depth))
                    }
                    reader.controls.layout = ReaderControls.Layout(body["layout"])
                    if let tint = reader.controls.layout?.selectionTintColor {
                        reader.controls.view?.tintColor = tint
                    }
                    reader.controls.atBookEnd = body["atBookEnd"] as? Bool == true
                    curlHost.isRTL = body["rtl"] as? Bool == true
                    curlHost.positionDidChange(
                        page: body["curlPage"] as? String, visit: body["curlVisit"] as? Int ?? 0,
                        atStart: body["atBookStart"] as? Bool == true
                    )
                    reader.controls.inLastSection = body["inLastSection"] as? Bool == true
                    reader.controls.conversionPosition = nil
                    reader.controls.searchHistory = UserDefaults.standard.stringArray(forKey: reader.publication.searchHistoryKey) ?? []
                    reader.controls.ready = true
                    syncCurlMode()
                    curlHost.schedulePrewarm()
                    log.info("Publication ready")
                case "section-loading":
                    if importDirectory == nil {
                        let loading = body["loading"] as? Bool == true
                        reader.controls.coverLoading = loading && body["cover"] as? Bool == true
                        reader.controls.sectionLoading = loading
                    }
                case "navigation-state":
                    if importDirectory == nil {
                        let active = body["active"] as? Bool == true
                        let kind = body["kind"] as? String
                        reader.controls.navigationActive = active
                        reader.controls.jumping = active && (kind == "jump" || kind == "sync")
                        if !active { curlHost.schedulePrewarm() }
                    }
                case "position":
                    guard ready, reader.controls.ready, let position = body["position"] as? String, position.count <= 16_384,
                          position.hasPrefix("epubcfi(") else { throw PublicationError.invalid }
                    let fraction = body["fraction"] as? Double
                    let validFraction = fraction.flatMap { (0...1).contains($0) ? $0 : nil }
                    let anchor = ReaderAnchor(cfi: position, chapter: body["chapter"] as? String, fraction: validFraction)
                    let positionChanged = reader.controls.position.map { $0 != anchor } ?? false
                    reader.controls.currentChapterHref = body["chapterHref"] as? String
                    reader.controls.position = anchor
                    reader.controls.atBookEnd = body["atBookEnd"] as? Bool == true
                    reader.controls.inLastSection = body["inLastSection"] as? Bool == true
                    let activity = (body["activity"] as? String).flatMap(AutomaticReadingTimer.Activity.init(rawValue:)) ?? .passive
                    reader.controls.readingActivity.send((anchor, activity))
                    UserDefaults.standard.set(position, forKey: reader.publication.positionKey)
                    curlHost.positionDidChange(
                        page: body["curlPage"] as? String, visit: body["curlVisit"] as? Int ?? 0,
                        atStart: body["atBookStart"] as? Bool == true,
                        positionChanged: positionChanged
                    )
                case "bookmark-state":
                    guard ready, reader.controls.ready, let cfi = body["cfi"] as? String,
                          cfi.hasPrefix("epubcfi("), cfi.count <= 16_384,
                          let canToggle = body["canToggle"] as? Bool else { throw PublicationError.invalid }
                    reader.controls.bookmarkState = ReaderControls.BookmarkState(cfi: cfi, id: body["id"] as? String, canToggle: canToggle)
                case "idea-hit":
                    func parseHits(_ raw: Any?) -> [ReaderControls.AnnotationHit] {
                        guard let items = raw as? [[String: Any]] else { return [] }
                        return items.compactMap { item in
                            guard let id = item["id"] as? String, !id.isEmpty,
                                  let cfi = item["cfi"] as? String, cfi.hasPrefix("epubcfi("), cfi.count <= 10_000,
                                  let text = item["text"] as? String, text.utf16.count <= 100_000 else { return nil }
                            let spineHref = (item["spineHref"] as? String).flatMap { $0.isEmpty ? nil : $0 }
                            let rawOffset = (item["textOffset"] as? Int) ?? (item["textOffset"] as? NSNumber)?.intValue
                            let textOffset = rawOffset.flatMap { $0 >= 0 ? $0 : nil }
                            let rect: CGRect?
                            if let rectDict = item["rect"] as? [String: Double],
                               let x = rectDict["x"], let y = rectDict["y"],
                               let width = rectDict["width"], let height = rectDict["height"] {
                                rect = CGRect(x: x, y: y, width: width, height: height)
                            } else {
                                rect = nil
                            }
                            return ReaderControls.AnnotationHit(
                                id: id,
                                cfi: cfi,
                                text: text,
                                rect: rect,
                                spineHref: spineHref,
                                textOffset: textOffset,
                                isFriend: item["isFriend"] as? Bool == true
                            )
                        }
                    }
                    let ideas = parseHits(body["ideas"])
                    guard !ideas.isEmpty else { break }
                    let highlights = parseHits(body["highlights"])
                    reader.controls.selection = nil
                    reader.controls.selectionRect = nil
                    reader.controls.selectionGeometry = nil
                    reader.controls.selectedMarkID = nil
                    reader.controls.activeIdeaHit = ReaderControls.IdeaHitEvent(
                        ideas: ideas,
                        highlights: highlights,
                        chapter: body["chapter"] as? String
                    )
                case "selection":
                    if let cfi = body["cfi"] as? String, cfi.hasPrefix("epubcfi("), cfi.count <= 10_000,
                       let text = body["text"] as? String, !text.isEmpty, text.utf16.count <= 100_000 {
                        let spineHref = (body["spineHref"] as? String).flatMap { $0.isEmpty ? nil : $0 }
                        let rawOffset = (body["textOffset"] as? Int) ?? (body["textOffset"] as? NSNumber)?.intValue
                        let textOffset = rawOffset.flatMap { $0 >= 0 ? $0 : nil }
                        let annotationId = (body["annotationId"] as? String).flatMap { $0.isEmpty ? nil : $0 }
                        reader.controls.dismissIdeaPopover()
                        reader.controls.selectedMarkID = annotationId
                        reader.controls.selection = ReaderAnchor(
                            cfi: cfi,
                            text: text,
                            chapter: body["chapter"] as? String,
                            spineHref: spineHref,
                            textOffset: textOffset
                        )
                        let parseRect: (Any?) -> CGRect? = { raw in
                            guard let dict = raw as? [String: Double],
                                  let x = dict["x"], let y = dict["y"],
                                  let width = dict["width"], let height = dict["height"] else {
                                return nil
                            }
                            return CGRect(x: x, y: y, width: width, height: height)
                        }
                        let boundingRect = parseRect(body["rect"])
                        reader.controls.selectionRect = boundingRect
                        if let geom = body["geometry"] as? [String: Any],
                           let rect = parseRect(geom["rect"]) ?? boundingRect {
                            let focusRect = parseRect(geom["focusRect"]) ?? rect
                            let fontSize = CGFloat((geom["fontSize"] as? Double) ?? 18)
                            let lineHeight = CGFloat((geom["lineHeight"] as? Double) ?? Double(fontSize * 1.5))
                            let preferBelow = (geom["preferBelow"] as? Bool) ?? false
                            let isNative = (geom["isNative"] as? Bool) ?? (annotationId == nil)
                            reader.controls.selectionGeometry = ReaderControls.SelectionGeometry(
                                boundingRect: rect,
                                focusRect: focusRect,
                                lineHeight: lineHeight,
                                fontSize: fontSize,
                                preferBelow: preferBelow,
                                isNative: isNative
                            )
                        } else {
                            reader.controls.selectionGeometry = nil
                        }
                    } else {
                        reader.controls.selection = nil
                        reader.controls.selectionRect = nil
                        reader.controls.selectionGeometry = nil
                        reader.controls.selectedMarkID = nil
                    }
                case "search":
                    guard body["generation"] as? Int == reader.controls.searchGeneration else { break }
                    let results = try JSONSerialization.data(withJSONObject: body["matches"] ?? [])
                    let matches = try JSONDecoder().decode([ReaderControls.SearchMatch].self, from: results)
                    let controls = reader.controls
                    let unique = matches.filter { controls.searchMatchIDs.insert($0.cfi).inserted }
                    if !unique.isEmpty { controls.matches.append(contentsOf: unique) }
                    controls.searchProgress = (body["progress"] as? Double) ?? controls.searchProgress
                    if let history = body["searchHistory"] as? [String] {
                        controls.searchHistory = history
                        UserDefaults.standard.set(history, forKey: reader.publication.searchHistoryKey)
                    }
                    if let status = body["status"] as? String {
                        controls.searchFailed = status == "partial" || status == "canceled"
                        controls.searchTruncated = status == "truncated"
                        controls.searching = false
                    }
                case "appearance-layout":
                    guard let layout = ReaderControls.Layout(body["layout"]) else { break }
                    let flowChanged = reader.controls.layout?.scrolling != layout.scrolling
                    reader.controls.layout = layout
                    syncCurlMode()
                    if flowChanged {
                        curlHost.cancelActiveTurn()
                        curlHost.schedulePrewarm()
                    } else if body["renderedPageChanged"] as? Bool == true {
                        curlHost.renderedPageDidChange()
                    }
                    if let tint = reader.controls.layout?.selectionTintColor {
                        reader.controls.view?.tintColor = tint
                    }
                case "native-gutter-limit":
                    if let limit = body["limit"] as? Double, (0...120).contains(limit),
                       reader.controls.horizontalPaddingLimit != limit {
                        reader.controls.horizontalPaddingLimit = limit
                    }
                case "auto-reading-state":
                    let data = try JSONSerialization.data(withJSONObject: body)
                    reader.controls.autoReadingState = try JSONDecoder().decode(ReaderControls.AutoReadingState.self, from: data)
                case "media-overlay-state":
                    let parsed = MediaOverlayMetadata.parse(body)
                    reader.controls.mediaOverlayMetadata = parsed
                    reader.controls.mediaOverlayAvailable = parsed.available
                    reader.controls.mediaOverlayPlaying = body["playing"] as? Bool == true
                    reader.controls.mediaOverlayPaused = body["paused"] as? Bool == true
                    reader.controls.mediaOverlayLoading = body["loading"] as? Bool == true
                    reader.controls.mediaOverlayLabel = parsed.label
                case "media-overlay-section":
                    let requestID = (body["requestId"] as? NSNumber)?.int64Value ?? -1
                    let parsed = MediaOverlayMetadata.parse(body)
                    reader.controls.resolveMediaOverlaySection(requestID: requestID, metadata: parsed)
                case "inline-media-playing":
                    reader.controls.onInlineMediaPlaying?()
                case "inline-media-failed":
                    if ready { reader.onInlineMediaFailure?() }
                case "open-publication-media":
                    guard ready, let manifest = reader.publication.manifest, let server = reader.server,
                          let index = body["index"] as? Int, manifest.entries.indices.contains(index),
                          manifest.entries[index].isMedia else { throw PublicationError.invalid }
                    reader.onPlayMedia?(try server.publicationPlayerItem(manifest.entries[index], content: reader.publication.content))
                case "open-image":
                    guard ready, let base64 = body["dataBase64"] as? String, !base64.isEmpty else { break }
                    let mimeType = body["mimeType"] as? String ?? "image/png"
                    let alt = body["alt"] as? String ?? ""
                    let title = body["title"] as? String ?? ""
                    let sectionIndex = body["sectionIndex"] as? Int ?? 0
                    let sourceRect: CGRect? = {
                        guard let raw = body["rect"] as? [String: Any],
                              let x = (raw["x"] as? NSNumber)?.doubleValue,
                              let y = (raw["y"] as? NSNumber)?.doubleValue,
                              let w = (raw["width"] as? NSNumber)?.doubleValue,
                              let h = (raw["height"] as? NSNumber)?.doubleValue,
                              w > 0, h > 0 else { return nil }
                        return CGRect(x: x, y: y, width: w, height: h)
                    }()
                    Task { @MainActor [weak self] in
                        let decoded = await Task.detached(priority: .userInitiated) {
                            ReaderPublicationImage.decode(
                                base64: base64,
                                mimeType: mimeType,
                                alt: alt,
                                title: title,
                                sectionIndex: sectionIndex,
                                sourceRect: sourceRect
                            )
                        }.value
                        guard let self, self.ready, let decoded else { return }
                        self.reader.onOpenImage?(decoded)
                    }
                case "speech-interrupted":
                    if ready { reader.controls.speech.stop(clearReader: false) }
                case "footnote-state":
                    reader.controls.footnoteOpen = body["open"] as? Bool == true
                case "copy-text":
                    if let text = body["text"] as? String, !text.isEmpty {
                        UIPasteboard.general.string = text
                    }
                case "navigation-history":
                    reader.controls.canGoBack = body["canGoBack"] as? Bool == true
                    reader.controls.canGoForward = body["canGoForward"] as? Bool == true
                case "end-of-book-action":
                    if let action = body["action"] as? String,
                       ["finish", "close", "review", "notes", "stats"].contains(action) {
                        reader.onEndOfBookAction?(action)
                    }
                case "tap":
                    if let raw = body["zone"] as? String, let zone = TapZone(rawValue: raw) {
                        if lastEffectiveCurl, zone != .center, reader.controls.layout?.scrolling == false,
                           let origin = body["curlVisit"] as? Int, origin != curlHost.visit { break }
                        reader.onTapZone?(zone)
                    }
                case "failed": fail(body["reason"] as? String)
                case "navigation-failed":
                    reader.controls.jumping = false
                    if ready && reader.controls.ready { reader.onNavigationFailure?() }
                default: throw PublicationError.invalid
                }
                replyHandler(true, nil)
            } catch {
                replyHandler(nil, error.localizedDescription)
            }
        }

        private func receiveChunk(_ body: [String: Any]) throws {
            let names = ["epub": "book.epub", "text": "normalized.txt", "facts": "txt.json",
                         "cover": DevicePublicationImport.coverStagingName]
            guard !ready,
                  let directory = importDirectory,
                  let kind = body["kind"] as? String, let name = names[kind] else { throw PublicationError.invalid }
            let publication = reader.publication
            let isCover = kind == "cover"
            guard isCover ? (publication.format == "epub" && !publication.wordCountOnly) : publication.conversion != nil else {
                throw PublicationError.invalid
            }
            let limit = isCover ? DeviceLibrary.maxCoverBytes : ReadingPublication.maxFileSize
            guard let offset = body["offset"] as? Int, offset == written[kind, default: 0],
                  let base64 = body["base64"] as? String, base64.count <= 350_000,
                  let bytes = Data(base64Encoded: base64), !bytes.isEmpty,
                  offset + bytes.count <= limit else { throw PublicationError.size }
            let destination = directory.appendingPathComponent(name)
            if offset == 0 {
                try bytes.write(to: destination, options: .withoutOverwriting)
            } else {
                let file = try FileHandle(forWritingTo: destination)
                defer { try? file.close() }
                try file.seek(toOffset: UInt64(offset))
                try file.write(contentsOf: bytes)
            }
            written[kind] = offset + bytes.count
        }
    }
}
