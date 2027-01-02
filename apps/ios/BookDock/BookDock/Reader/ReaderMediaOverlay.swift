import AVFoundation
import Combine
import MediaPlayer
import OSLog
import UIKit

/// Shared sleep timer for iOS reader audio playback (TTS and EPUB Media Overlays).
@MainActor
final class ReaderSleepTimer: ObservableObject {
    enum Mode: Equatable {
        case off
        case minutes
        case endOfChapter
    }

    @Published private(set) var mode: Mode = .off
    @Published private(set) var remainingSeconds: Int = 0
    @Published private(set) var totalMinutes: Int = 0
    @Published private(set) var remainingChapters: Int = 0
    @Published private(set) var totalChapters: Int = 0

    var isActive: Bool {
        (mode == .endOfChapter && remainingChapters > 0) || (mode == .minutes && remainingSeconds > 0)
    }

    var formattedCountdown: String {
        let safe = max(0, remainingSeconds)
        return String(format: "%02d:%02d", safe / 60, safe % 60)
    }

    var shortBadgeText: String? {
        switch mode {
        case .minutes where remainingSeconds > 0:
            return formattedCountdown
        case .endOfChapter where remainingChapters > 1:
            return String(format: bookDockText("播完 %d 章"), remainingChapters)
        case .endOfChapter where remainingChapters == 1:
            return bookDockText("播完当前章")
        default:
            return nil
        }
    }

    private var timerTask: Task<Void, Never>?
    var onExpired: (() -> Void)?

    func setMinutes(_ minutes: Int) {
        let clamped = min(720, max(1, minutes))
        timerTask?.cancel()
        mode = .minutes
        totalMinutes = clamped
        remainingSeconds = clamped * 60
        remainingChapters = 0
        totalChapters = 0
        timerTask = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                guard let self, !Task.isCancelled, self.mode == .minutes else { break }
                let next = self.remainingSeconds - 1
                if next <= 0 {
                    self.cancel()
                    self.onExpired?()
                    break
                } else {
                    self.remainingSeconds = next
                }
            }
        }
    }

    func setChapters(_ count: Int) {
        let clamped = min(20, max(1, count))
        timerTask?.cancel()
        timerTask = nil
        mode = .endOfChapter
        totalMinutes = 0
        remainingSeconds = 0
        remainingChapters = clamped
        totalChapters = clamped
    }

    func setEndOfChapter() {
        setChapters(1)
    }

    func cancel() {
        timerTask?.cancel()
        timerTask = nil
        mode = .off
        totalMinutes = 0
        remainingSeconds = 0
        remainingChapters = 0
        totalChapters = 0
    }

    @discardableResult
    func onChapterBoundaryReached() -> Bool {
        guard mode == .endOfChapter else { return false }
        let next = remainingChapters - 1
        if next <= 0 {
            cancel()
            onExpired?()
            return true
        }
        remainingChapters = next
        return false
    }
}

enum ReaderSystemMediaLabels {
    /// Formats system media control metadata with chapter/track as primary title
    /// and `Author - Book Title` as artist subtitle.
    static func format(
        chapterOrTrack: String?,
        bookTitle: String?,
        author: String?,
        fallbackTitle: String
    ) -> (title: String, artist: String) {
        let cleanChapter = chapterOrTrack?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let cleanBook = bookTitle?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let cleanAuthor = author?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""

        if !cleanChapter.isEmpty {
            let subtitle: String
            if !cleanAuthor.isEmpty && !cleanBook.isEmpty {
                subtitle = "\(cleanAuthor) - \(cleanBook)"
            } else if !cleanBook.isEmpty {
                subtitle = cleanBook
            } else if !cleanAuthor.isEmpty {
                subtitle = cleanAuthor
            } else {
                subtitle = "BookDock"
            }
            return (cleanChapter, subtitle)
        } else {
            let primary = cleanBook.isEmpty ? fallbackTitle : cleanBook
            let subtitle = cleanAuthor.isEmpty ? "BookDock" : cleanAuthor
            return (primary, subtitle)
        }
    }

    static func formatClock(_ seconds: Double) -> String {
        guard seconds.isFinite, seconds >= 0 else { return "00:00" }
        let total = Int(seconds)
        let h = total / 3600
        let m = (total % 3600) / 60
        let s = total % 60
        return h > 0 ? String(format: "%d:%02d:%02d", h, m, s) : String(format: "%02d:%02d", m, s)
    }
}

struct MediaOverlayCue: Equatable {
    let index: Int
    let audioHref: String
    let clipBegin: Double?
    let clipEnd: Double?

    static func parse(_ dict: [String: Any]) -> MediaOverlayCue? {
        guard let href = (dict["audioHref"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
              !href.isEmpty else { return nil }
        let idx = (dict["index"] as? NSNumber)?.intValue ?? 0
        let begin = (dict["clipBegin"] as? NSNumber)?.doubleValue
        let end = (dict["clipEnd"] as? NSNumber)?.doubleValue
        return MediaOverlayCue(
            index: idx,
            audioHref: href,
            clipBegin: (begin?.isFinite == true && (begin ?? -1) >= 0) ? begin : nil,
            clipEnd: (end?.isFinite == true && (end ?? -1) >= 0) ? end : nil
        )
    }
}

struct MediaOverlayMetadata: Equatable {
    var available: Bool = false
    var sectionIndex: Int = -1
    var label: String = ""
    var cues: [MediaOverlayCue] = []
    var hasPrevSection: Bool = false
    var hasNextSection: Bool = false

    static func parse(_ body: [String: Any]) -> MediaOverlayMetadata {
        let rawCues = body["cues"] as? [[String: Any]] ?? []
        let cues = rawCues.compactMap(MediaOverlayCue.parse)
        let available = (body["available"] as? Bool == true) || !cues.isEmpty
        return MediaOverlayMetadata(
            available: available && !cues.isEmpty,
            sectionIndex: (body["sectionIndex"] as? NSNumber)?.intValue ?? -1,
            label: (body["label"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines),
            cues: cues,
            hasPrevSection: body["hasPrevSection"] as? Bool == true,
            hasNextSection: body["hasNextSection"] as? Bool == true
        )
    }
}

/// Native AVPlayer-based EPUB Media Overlay player for iOS.
/// Streams remote server books over HTTP 206 Range and local/cached EPUBs from LocalEpubArchive,
/// sharing MPNowPlayingInfoCenter, MPRemoteCommandCenter (including lock-screen seek), and ReaderSleepTimer.
@MainActor
final class ReaderMediaOverlayPlayer: ObservableObject {
    enum Status: Equatable {
        case idle, loading, playing, paused, failed

        var isActive: Bool {
            self == .loading || self == .playing || self == .paused
        }
    }

    @Published private(set) var status: Status = .idle
    @Published private(set) var sectionIndex: Int = -1
    @Published private(set) var cueIndex: Int = 0
    @Published private(set) var currentTime: Double = 0
    @Published private(set) var duration: Double = 0
    @Published private(set) var rate: Double = 1.0
    @Published private(set) var label: String = ""
    @Published private(set) var hasPrevSection: Bool = false
    @Published private(set) var hasNextSection: Bool = false
    @Published private(set) var errorMessage: String?

    var isActive: Bool { status.isActive }

    private weak var controls: ReaderControls?
    private var serverProvider: () -> BookDockServer? = { nil }
    private var publicationProvider: () -> ReadingPublication? = { nil }
    private var onBeforePlay: () -> Void = {}
    private var onChapterBoundaryReached: () -> Bool = { false }

    private var sectionCues: [MediaOverlayCue] = []
    private var playbackCues: [MediaOverlayCue] = []
    private var atChapterEnd = false
    private var activeAudioHref: String?
    private var player: AVPlayer?
    private var tempFileURL: URL?
    private var timeObserver: Any?
    private var endObserver: NSObjectProtocol?
    private var failObserver: NSObjectProtocol?
    private var remoteTargets: [Any] = []
    private var artworkImage: UIImage?
    private var generation = 0
    private var loadTask: Task<Void, Never>?
    private var cacheTask: Task<Void, Never>?
    private var lastHighlightedCueIndex = -1
    private var interruptedWhilePlaying = false
    private nonisolated(unsafe) var interruptionObserver: NSObjectProtocol?
    private nonisolated(unsafe) var routeChangeObserver: NSObjectProtocol?

    init() {
        installAudioSessionObservers()
    }

    deinit {
        if let obs = interruptionObserver { NotificationCenter.default.removeObserver(obs) }
        if let obs = routeChangeObserver { NotificationCenter.default.removeObserver(obs) }
    }

    func configure(
        controls: ReaderControls,
        serverProvider: @escaping () -> BookDockServer?,
        publicationProvider: @escaping () -> ReadingPublication?,
        onBeforePlay: @escaping () -> Void,
        onChapterBoundaryReached: @escaping () -> Bool
    ) {
        self.controls = controls
        self.serverProvider = serverProvider
        self.publicationProvider = publicationProvider
        self.onBeforePlay = onBeforePlay
        self.onChapterBoundaryReached = onChapterBoundaryReached
    }

    func updateArtwork(_ image: UIImage?) {
        artworkImage = image
        if isActive { updateNowPlaying(playing: status == .playing) }
    }

    func start(from meta: MediaOverlayMetadata) {
        guard meta.available, !meta.cues.isEmpty else { return }
        sectionCues = meta.cues
        sectionIndex = meta.sectionIndex
        label = meta.label
        hasPrevSection = meta.hasPrevSection
        hasNextSection = meta.hasNextSection
        errorMessage = nil
        playCue(sectionIndex: meta.sectionIndex, targetCueIndex: 0)
    }

    func toggle(from meta: MediaOverlayMetadata) {
        switch status {
        case .playing: pause()
        case .paused: resume()
        case .loading: break
        case .idle, .failed: start(from: meta)
        }
    }

    func pause() {
        guard status == .playing, let player else { return }
        player.pause()
        status = .paused
        updateNowPlaying(playing: false)
    }

    func resume() {
        guard status == .paused, let player else { return }
        if atChapterEnd {
            if hasNextSection { loadAndPlaySection(sectionIndex + 1) } else { stop() }
            return
        }
        onBeforePlay()
        controls?.prepareMediaOverlay()
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .spokenAudio)
        try? AVAudioSession.sharedInstance().setActive(true)
        player.play()
        player.rate = Float(rate)
        status = .playing
        updateNowPlaying(playing: true)
    }

    func setRate(_ newRate: Double) {
        let clamped = newRate.isFinite ? min(2.0, max(0.5, newRate)) : 1.0
        rate = clamped
        if status == .playing {
            player?.rate = Float(clamped)
            updateNowPlaying(playing: true)
        }
    }

    func seek(to seconds: Double) {
        guard let player else { return }
        let begin = playbackCues.first?.clipBegin ?? 0
        let end = playbackCues.last?.clipEnd ?? duration
        let target = max(begin, end > begin ? min(end, seconds) : seconds)
        atChapterEnd = false
        let cmTime = CMTime(seconds: target, preferredTimescale: 600)
        player.seek(to: cmTime, toleranceBefore: .zero, toleranceAfter: .zero)
        currentTime = target
        let detected = Self.findCueIndex(in: playbackCues, at: target)
        cueIndex = detected
        syncHighlight(detected)
        updateNowPlaying(playing: status == .playing)
    }

    func previous() {
        let currentCue = sectionCues.indices.contains(cueIndex) ? sectionCues[cueIndex] : nil
        let cueBegin = currentCue?.clipBegin ?? (cueIndex > 0 ? sectionCues[cueIndex - 1].clipEnd ?? 0 : 0)
        if currentTime > cueBegin + 3.0 {
            seek(to: cueBegin)
            return
        }
        if cueIndex > 0, sectionIndex >= 0 {
            playCue(sectionIndex: sectionIndex, targetCueIndex: cueIndex - 1)
            return
        }
        if currentTime > 2.0 {
            seek(to: 0)
            return
        }
        if hasPrevSection, sectionIndex > 0 {
            loadAndPlaySection(sectionIndex - 1)
        }
    }

    func next() {
        if cueIndex + 1 < sectionCues.count, sectionIndex >= 0 {
            playCue(sectionIndex: sectionIndex, targetCueIndex: cueIndex + 1)
            return
        }
        if duration > 0, currentTime < duration - 1.5 {
            seek(to: min(duration, currentTime + 15.0))
            return
        }
        if hasNextSection, sectionIndex >= 0 {
            loadAndPlaySection(sectionIndex + 1)
        }
    }

    func stop(clearHighlight: Bool = true) {
        let wasActive = isActive
        generation += 1
        loadTask?.cancel()
        loadTask = nil
        releasePlayer()
        if clearHighlight { controls?.clearMediaOverlayHighlight() }
        lastHighlightedCueIndex = -1
        interruptedWhilePlaying = false
        status = .idle
        currentTime = 0
        duration = 0
        errorMessage = nil
        if wasActive {
            clearRemoteCommands()
            try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        }
    }

    // MARK: - Internal playback

    private func loadAndPlaySection(_ targetSection: Int) {
        guard let controls else { return }
        generation += 1
        let currentGen = generation
        loadTask?.cancel()
        releasePlayer()
        status = .loading
        loadTask = Task { [weak self] in
            let meta = await controls.loadMediaOverlaySection(targetSection)
            guard let self, self.generation == currentGen else { return }
            guard let meta, meta.available, !meta.cues.isEmpty else {
                self.stop()
                return
            }
            self.start(from: meta)
        }
    }

    private func playCue(sectionIndex: Int, targetCueIndex: Int) {
        guard sectionCues.indices.contains(targetCueIndex) else { return }
        let cue = sectionCues[targetCueIndex]
        playbackCues = contiguousCues(at: targetCueIndex)
        atChapterEnd = false
        onBeforePlay()
        controls?.prepareMediaOverlay()

        if let player, activeAudioHref == cue.audioHref {
            let begin = cue.clipBegin ?? 0
            try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .spokenAudio)
            try? AVAudioSession.sharedInstance().setActive(true)
            player.currentItem?.forwardPlaybackEndTime = playbackEndTime
            player.seek(to: CMTime(seconds: begin, preferredTimescale: 600), toleranceBefore: .zero, toleranceAfter: .zero)
            player.play()
            player.rate = Float(rate)
            self.sectionIndex = sectionIndex
            cueIndex = targetCueIndex
            currentTime = begin
            status = .playing
            errorMessage = nil
            syncHighlight(targetCueIndex)
            updateNowPlaying(playing: true)
            return
        }

        generation += 1
        let currentGen = generation
        loadTask?.cancel()
        releasePlayer()
        self.sectionIndex = sectionIndex
        cueIndex = targetCueIndex
        currentTime = cue.clipBegin ?? 0
        duration = 0
        status = .loading
        errorMessage = nil
        registerRemoteCommands()

        loadTask = Task { [weak self] in
            guard let self else { return }
            do {
                let (item, tempURL) = try await self.resolvePlayerItem(for: cue.audioHref)
                guard self.generation == currentGen else {
                    if let tempURL { try? FileManager.default.removeItem(at: tempURL) }
                    return
                }
                try AVAudioSession.sharedInstance().setCategory(.playback, mode: .spokenAudio)
                try AVAudioSession.sharedInstance().setActive(true)
                item.forwardPlaybackEndTime = self.playbackEndTime
                let avPlayer = AVPlayer(playerItem: item)
                self.player = avPlayer
                self.tempFileURL = tempURL
                self.activeAudioHref = cue.audioHref
                self.installPlayerObservers(avPlayer, item: item, expectedGen: currentGen)

                if let begin = cue.clipBegin, begin > 0 {
                    await avPlayer.seek(to: CMTime(seconds: begin, preferredTimescale: 600), toleranceBefore: .zero, toleranceAfter: .zero)
                }
                guard self.generation == currentGen else { return }
                avPlayer.play()
                avPlayer.rate = Float(self.rate)
                self.status = .playing
                self.syncHighlight(targetCueIndex)
                self.updateNowPlaying(playing: true)
            } catch {
                guard self.generation == currentGen else { return }
                self.fail(bookDockText("无法播放随书音频。"))
            }
        }
    }

    private func resolvePlayerItem(for audioHref: String) async throws -> (AVPlayerItem, URL?) {
        guard let publication = publicationProvider() else {
            throw ReaderServiceError.unavailable
        }
        if let localURL = publication.input {
            let normalized = audioHref.trimmingCharacters(in: .whitespacesAndNewlines)
                .trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            let extractedURL: URL = try await Task.detached(priority: .userInitiated) {
                let archive = try LocalEpubArchive(url: localURL)
                guard let data = try archive.data(for: normalized) else {
                    throw ReaderServiceError.unavailable
                }
                let ext = URL(fileURLWithPath: normalized).pathExtension
                let tmp = FileManager.default.temporaryDirectory
                    .appendingPathComponent("bookdock-mo-\(UUID().uuidString).\(ext.isEmpty ? "mp3" : ext)")
                try data.write(to: tmp, options: .atomic)
                return tmp
            }.value
            return (AVPlayerItem(url: extractedURL), extractedURL)
        }
        guard let server = serverProvider() else {
            throw ReaderServiceError.unavailable
        }
        let normalized = audioHref.trimmingCharacters(in: .whitespacesAndNewlines)
            .trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let ext = URL(fileURLWithPath: normalized).pathExtension
        if let scope = try? server.readingScope(publication.content) {
            let accountKey = ReadingContent.hash([server.baseURL.absoluteString, server.accountID ?? ""])
            let bookKey = ReadingContent.hash([scope.book])
            let entryKey = ReadingContent.hash([normalized])
            if let cachedURL = await ReaderContentCache.shared.mediaURL(
                scope: accountKey, book: bookKey, revision: scope.revision, key: entryKey, ext: ext
            ) {
                return (AVPlayerItem(url: cachedURL), nil)
            }
            let item = try server.publicationPlayerItem(path: normalized, content: publication.content)
            if let urlAsset = item.asset as? AVURLAsset {
                cacheTask?.cancel()
                cacheTask = Task.detached(priority: .utility) {
                    var req = URLRequest(url: urlAsset.url)
                    if let cookies = server.cookies?.cookies(for: urlAsset.url)?.filter({ $0.name == "bd_token" }),
                       !cookies.isEmpty {
                        req.allHTTPHeaderFields = HTTPCookie.requestHeaderFields(with: cookies)
                    }
                    guard let (downloaded, response) = try? await URLSession.shared.download(for: req),
                          let http = response as? HTTPURLResponse,
                          (200...299).contains(http.statusCode) else { return }
                    await ReaderContentCache.shared.storeMedia(
                        scope: accountKey, book: bookKey, revision: scope.revision, key: entryKey, ext: ext, from: downloaded
                    )
                }
            }
            return (item, nil)
        }
        let item = try server.publicationPlayerItem(path: normalized, content: publication.content)
        return (item, nil)
    }

    private func installPlayerObservers(_ player: AVPlayer, item: AVPlayerItem, expectedGen: Int) {
        let interval = CMTime(seconds: 0.25, preferredTimescale: 600)
        timeObserver = player.addPeriodicTimeObserver(forInterval: interval, queue: .main) { [weak self] time in
            Task { @MainActor [weak self] in
                guard let self, self.generation == expectedGen, self.status == .playing else { return }
                let sec = time.seconds
                if sec.isFinite, sec >= 0 { self.currentTime = sec }
                let dur = item.duration.seconds
                if dur.isFinite, dur > 0 { self.duration = dur }
                let detected = Self.findCueIndex(in: self.playbackCues, at: self.currentTime)
                if detected != self.cueIndex {
                    self.cueIndex = detected
                }
                if detected != self.lastHighlightedCueIndex {
                    self.syncHighlight(detected)
                }
            }
        }
        endObserver = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemDidPlayToEndTime,
            object: item,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self, self.generation == expectedGen else { return }
                self.handleTrackCompleted()
            }
        }
        failObserver = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemFailedToPlayToEndTime,
            object: item,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self, self.generation == expectedGen else { return }
                self.fail(bookDockText("无法播放随书音频。"))
            }
        }
    }

    private func handleTrackCompleted() {
        guard status == .playing else { return }
        let nextCueIdx = (playbackCues.last?.index ?? cueIndex) + 1
        if nextCueIdx < sectionCues.count {
            playCue(sectionIndex: sectionIndex, targetCueIndex: nextCueIdx)
            return
        }
        if onChapterBoundaryReached() {
            atChapterEnd = true
            pause()
            return
        }
        if hasNextSection, sectionIndex >= 0 {
            loadAndPlaySection(sectionIndex + 1)
            return
        }
        stop()
    }

    private var playbackEndTime: CMTime {
        guard let end = playbackCues.last?.clipEnd else { return .invalid }
        return CMTime(seconds: end, preferredTimescale: 600)
    }

    private func contiguousCues(at index: Int) -> [MediaOverlayCue] {
        func linked(_ left: MediaOverlayCue, _ right: MediaOverlayCue) -> Bool {
            left.audioHref == right.audioHref &&
                (left.clipEnd == nil || right.clipBegin == nil || left.clipEnd == right.clipBegin)
        }
        var first = index
        var last = index
        while first > 0 && linked(sectionCues[first - 1], sectionCues[first]) { first -= 1 }
        while last + 1 < sectionCues.count && linked(sectionCues[last], sectionCues[last + 1]) { last += 1 }
        return Array(sectionCues[first...last])
    }

    private func syncHighlight(_ cueIdx: Int) {
        guard sectionIndex >= 0 else { return }
        lastHighlightedCueIndex = cueIdx
        controls?.highlightMediaOverlayCue(sectionIndex: sectionIndex, cueIndex: cueIdx)
    }

    private func fail(_ message: String) {
        let wasActive = isActive
        releasePlayer()
        errorMessage = message
        status = .failed
        if wasActive {
            clearRemoteCommands()
            try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        }
    }

    private func releasePlayer() {
        if let obs = timeObserver, let player { player.removeTimeObserver(obs) }
        timeObserver = nil
        if let obs = endObserver { NotificationCenter.default.removeObserver(obs) }
        endObserver = nil
        if let obs = failObserver { NotificationCenter.default.removeObserver(obs) }
        failObserver = nil
        player?.pause()
        player?.replaceCurrentItem(with: nil)
        player = nil
        activeAudioHref = nil
        if let tmp = tempFileURL {
            try? FileManager.default.removeItem(at: tmp)
            tempFileURL = nil
        }
    }

    // MARK: - Remote commands & Now Playing

    private func registerRemoteCommands() {
        clearRemoteCommands()
        let center = MPRemoteCommandCenter.shared()
        let playToken = center.playCommand.addTarget { [weak self] _ in
            Task { @MainActor [weak self] in self?.resume() }
            return .success
        }
        let pauseToken = center.pauseCommand.addTarget { [weak self] _ in
            Task { @MainActor [weak self] in self?.pause() }
            return .success
        }
        let toggleToken = center.togglePlayPauseCommand.addTarget { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self else { return }
                if self.status == .paused { self.resume() }
                else if self.status == .playing { self.pause() }
            }
            return .success
        }
        let nextToken = center.nextTrackCommand.addTarget { [weak self] _ in
            Task { @MainActor [weak self] in self?.next() }
            return .success
        }
        let prevToken = center.previousTrackCommand.addTarget { [weak self] _ in
            Task { @MainActor [weak self] in self?.previous() }
            return .success
        }
        center.changePlaybackPositionCommand.isEnabled = true
        let seekToken = center.changePlaybackPositionCommand.addTarget { [weak self] event in
            guard let posEvent = event as? MPChangePlaybackPositionCommandEvent else { return .commandFailed }
            Task { @MainActor [weak self] in self?.seek(to: posEvent.positionTime) }
            return .success
        }
        remoteTargets = [playToken, pauseToken, toggleToken, nextToken, prevToken, seekToken]
    }

    private func clearRemoteCommands() {
        let center = MPRemoteCommandCenter.shared()
        for token in remoteTargets {
            center.playCommand.removeTarget(token)
            center.pauseCommand.removeTarget(token)
            center.togglePlayPauseCommand.removeTarget(token)
            center.nextTrackCommand.removeTarget(token)
            center.previousTrackCommand.removeTarget(token)
            center.changePlaybackPositionCommand.removeTarget(token)
        }
        remoteTargets.removeAll()
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
        MPNowPlayingInfoCenter.default().playbackState = .stopped
    }

    private func updateNowPlaying(playing: Bool) {
        let pub = publicationProvider()
        let formatted = ReaderSystemMediaLabels.format(
            chapterOrTrack: label,
            bookTitle: pub?.title,
            author: pub?.author,
            fallbackTitle: bookDockText("随书音频")
        )
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: formatted.title,
            MPMediaItemPropertyArtist: formatted.artist,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: currentTime,
            MPNowPlayingInfoPropertyPlaybackRate: playing ? rate : 0.0
        ]
        if duration > 0 {
            info[MPMediaItemPropertyPlaybackDuration] = duration
        }
        if let image = artworkImage {
            info[MPMediaItemPropertyArtwork] = MPMediaItemArtwork(boundsSize: image.size) { _ in image }
        }
        let center = MPNowPlayingInfoCenter.default()
        center.nowPlayingInfo = info
        center.playbackState = playing ? .playing : .paused
    }

    private func installAudioSessionObservers() {
        let center = NotificationCenter.default
        interruptionObserver = center.addObserver(
            forName: AVAudioSession.interruptionNotification,
            object: AVAudioSession.sharedInstance(),
            queue: .main
        ) { [weak self] notification in
            let typeRaw = notification.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt
            let optionsRaw = notification.userInfo?[AVAudioSessionInterruptionOptionKey] as? UInt
            Task { @MainActor [weak self] in
                guard let self, let typeRaw, let type = AVAudioSession.InterruptionType(rawValue: typeRaw) else { return }
                switch type {
                case .began:
                    if self.status == .playing {
                        self.interruptedWhilePlaying = true
                        self.pause()
                    }
                case .ended:
                    let shouldResume = optionsRaw.map { AVAudioSession.InterruptionOptions(rawValue: $0).contains(.shouldResume) } ?? false
                    let wasInterrupted = self.interruptedWhilePlaying
                    self.interruptedWhilePlaying = false
                    if wasInterrupted, shouldResume, self.status == .paused {
                        self.resume()
                    }
                @unknown default:
                    break
                }
            }
        }
        routeChangeObserver = center.addObserver(
            forName: AVAudioSession.routeChangeNotification,
            object: AVAudioSession.sharedInstance(),
            queue: .main
        ) { [weak self] notification in
            let reasonRaw = notification.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt
            Task { @MainActor [weak self] in
                guard let self, let reasonRaw,
                      let reason = AVAudioSession.RouteChangeReason(rawValue: reasonRaw),
                      reason == .oldDeviceUnavailable else { return }
                self.interruptedWhilePlaying = false
                if self.status == .playing { self.pause() }
                else if self.status == .loading { self.stop() }
            }
        }
    }

    static func findCueIndex(in cues: [MediaOverlayCue], at timeSec: Double) -> Int {
        guard !cues.isEmpty else { return 0 }
        for (i, cue) in cues.enumerated() {
            let begin = cue.clipBegin ?? 0
            if let end = cue.clipEnd {
                if timeSec >= begin && timeSec < end { return cue.index }
            } else {
                let nextBegin = i + 1 < cues.count ? cues[i + 1].clipBegin : nil
                if nextBegin == nil || timeSec < nextBegin! {
                    if timeSec >= begin || i == 0 { return cue.index }
                }
            }
        }
        return cues.last?.index ?? 0
    }
}
