import AVFoundation
import Combine
import MediaPlayer
import OSLog
import UIKit

@MainActor
final class ReaderSpeech: NSObject, ObservableObject, AVSpeechSynthesizerDelegate {
    struct Segment {
        let text: String
        let cfi: String
        let language: String?
        var sectionIndex: Int = -1
        var chapter: String? = nil
    }

    enum Engine {
        case system(voiceID: String?)
        case edge(server: BookDockServer?, account: ServerAccount?, voice: String?)
        case device(service: DeviceTTSService, voice: String?)
        case instance(server: BookDockServer, account: ServerAccount, serviceID: String, voice: String?)

        func matches(_ other: Engine) -> Bool {
            switch (self, other) {
            case let (.system(lhs), .system(rhs)):
                return lhs == rhs
            case let (.edge(lServer, lAccount, lVoice), .edge(rServer, rAccount, rVoice)):
                return lServer === rServer && lAccount == rAccount && lVoice == rVoice
            case let (.device(lService, lVoice), .device(rService, rVoice)):
                return lService == rService && lVoice == rVoice
            case let (.instance(lServer, lAccount, lService, lVoice), .instance(rServer, rAccount, rService, rVoice)):
                return lServer === rServer && lAccount == rAccount && lService == rService && lVoice == rVoice
            default:
                return false
            }
        }
    }

    enum State: Equatable { case idle, preparing, playing, paused, failed }

    enum PlaybackError: LocalizedError {
        case unavailable, noText, audio

        var errorDescription: String? {
            switch self {
            case .unavailable: bookDockText("所选朗读来源暂不可用。")
            case .noText: bookDockText("当前位置没有可朗读的文字。")
            case .audio: bookDockText("无法播放朗读音频。")
            }
        }
    }

    @Published private(set) var state: State = .idle
    @Published private(set) var segment: Segment?
    private(set) var error: Error?
    private weak var controls: ReaderControls?
    private let synthesizer = AVSpeechSynthesizer()
    private static let maxConcurrentPrefetches = 3
    private static let maxPrefetchCacheEntries = 10

    private var task: Task<Void, Never>?
    private var boundaryTask: Task<Void, Never>?
    private var peekTask: Task<Void, Never>?
    private var prefetchQueue: [Segment] = []
    private var prefetchTasks: [String: Task<InstanceSpeechAudio, Error>] = [:]
    private var prefetchOrder: [String] = []
    private var inFlightPrefetches = 0
    private var player: AVAudioPlayer?
    private var utterance: AVSpeechUtterance?
    private var generation = 0
    private var failedPosition: (segment: Segment, anchor: ReaderAnchor?)?
    private var activeEngine: Engine?
    private var activeRate: Double = 1
    private var pendingRestart: (engine: Engine, rate: Double, cfi: String?)?
    private var bookTitle: String?
    private var bookAuthor: String?
    private var artworkImage: UIImage?
    private var bufferedSegments: [Segment] = []
    var onBeforePlay: (() -> Void)?
    var onChapterBoundaryReached: (() -> Bool)?
    private var remoteTargets: [Any] = []
    private var interruptedWhilePlaying = false
    private nonisolated(unsafe) var interruptionObserver: NSObjectProtocol?
    private nonisolated(unsafe) var routeChangeObserver: NSObjectProtocol?

    init(controls: ReaderControls) {
        self.controls = controls
        super.init()
        synthesizer.delegate = self
        installAudioSessionObservers()
    }

    deinit {
        if let observer = interruptionObserver {
            NotificationCenter.default.removeObserver(observer)
        }
        if let observer = routeChangeObserver {
            NotificationCenter.default.removeObserver(observer)
        }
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
                self?.handleAudioInterruption(typeRaw: typeRaw, optionsRaw: optionsRaw)
            }
        }
        routeChangeObserver = center.addObserver(
            forName: AVAudioSession.routeChangeNotification,
            object: AVAudioSession.sharedInstance(),
            queue: .main
        ) { [weak self] notification in
            let reasonRaw = notification.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt
            Task { @MainActor [weak self] in
                self?.handleAudioRouteChange(reasonRaw: reasonRaw)
            }
        }
    }

    private func handleAudioInterruption(typeRaw: UInt?, optionsRaw: UInt?) {
        guard let typeRaw, let type = AVAudioSession.InterruptionType(rawValue: typeRaw) else { return }
        switch type {
        case .began:
            if state == .playing {
                interruptedWhilePlaying = true
                pause()
                BookDockLog.speech.info("Speech paused by audio interruption")
            }
        case .ended:
            let shouldResume = optionsRaw.map { AVAudioSession.InterruptionOptions(rawValue: $0).contains(.shouldResume) } ?? false
            let wasInterrupted = interruptedWhilePlaying
            interruptedWhilePlaying = false
            guard wasInterrupted, shouldResume, state == .paused else { return }
            try? AVAudioSession.sharedInstance().setActive(true)
            resume()
            BookDockLog.speech.info("Speech resumed after audio interruption")
        @unknown default:
            break
        }
    }

    private func handleAudioRouteChange(reasonRaw: UInt?) {
        guard let reasonRaw,
              let reason = AVAudioSession.RouteChangeReason(rawValue: reasonRaw),
              reason == .oldDeviceUnavailable else { return }
        interruptedWhilePlaying = false
        switch state {
        case .preparing:
            stop()
            BookDockLog.speech.info("Speech preparation canceled because audio output route disconnected")
        case .playing:
            pause()
            BookDockLog.speech.info("Speech paused because audio output route disconnected")
        case .idle, .paused, .failed:
            break
        }
    }

    static func systemVoices() -> [AVSpeechSynthesisVoice] { AVSpeechSynthesisVoice.speechVoices() }

    func updateArtwork(_ image: UIImage?) {
        artworkImage = image
        if state == .playing || state == .paused || state == .preparing {
            updateNowPlaying(playing: state != .paused)
        }
    }

    func skipNextChapter() {
        skip(action: "nextChapter")
    }

    func skipPreviousChapter() {
        skip(action: "prevChapter")
    }

    func recenter() {
        guard let controls, let segment,
              state == .playing || state == .paused || state == .preparing else { return }
        Task { @MainActor [weak controls] in
            _ = try? await controls?.speechCommand("recenter", segment: segment)
        }
    }

    func restartFromCurrentPage() {
        guard let engine = activeEngine,
              state == .playing || state == .paused || state == .preparing else { return }
        start(engine: engine, rate: activeRate, title: bookTitle, author: bookAuthor, artwork: artworkImage, fromCFI: nil)
    }

    private func skip(action: String) {
        guard let controls, let engine = activeEngine,
              state == .playing || state == .paused || state == .preparing else { return }
        let current = generation
        let title = bookTitle
        let artwork = artworkImage
        let rate = activeRate
        Task { @MainActor [weak self, weak controls] in
            guard let self, let controls, generation == current else { return }
            guard let target = try? await controls.speechCommand(action),
                  generation == current else { return }
            self.start(engine: engine, rate: rate, title: title, artwork: artwork, fromCFI: target.cfi)
        }
    }

    func start(engine: Engine = .system(voiceID: nil), rate: Double = 1, title: String? = nil,
               author: String? = nil, artwork: UIImage? = nil, fromCFI: String? = nil) {
        guard let controls, controls.ready, rate.isFinite, (0.5...2).contains(rate) else {
            fail(PlaybackError.unavailable)
            return
        }
        let initialSegment = fromCFI.map { Segment(text: "", cfi: $0, language: nil) }
            ?? (failedPosition?.anchor == controls.position ? failedPosition?.segment : nil)
        let retainedArtwork = artwork ?? artworkImage
        let retainedAuthor = author ?? bookAuthor
        onBeforePlay?()
        stop()
        activeEngine = engine
        activeRate = rate
        bookTitle = title
        bookAuthor = retainedAuthor
        artworkImage = retainedArtwork
        let current = generation
        error = nil
        state = .preparing
        registerRemoteCommands()
        updateNowPlaying(playing: true)
        task = Task { [weak self, weak controls] in
            guard let self, let controls else { return }
            let audioSession = AVAudioSession.sharedInstance()
            do {
                try audioSession.setCategory(.playback, mode: .spokenAudio)
                try audioSession.setActive(true)
                var candidate = try await controls.speechCommand("start", segment: initialSegment)
                try Task.checkCancellation()
                guard candidate != nil else { throw PlaybackError.noText }
                self.bufferedSegments.removeAll()
                var lastSectionIndex = candidate?.sectionIndex ?? -1
                while let currentSegment = candidate {
                    try Task.checkCancellation()
                    if lastSectionIndex >= 0, currentSegment.sectionIndex >= 0, currentSegment.sectionIndex != lastSectionIndex {
                        if self.onChapterBoundaryReached?() == true {
                            self.segment = currentSegment
                            self.state = .paused
                            self.pendingRestart = (engine, self.activeRate, currentSegment.cfi)
                            self.updateNowPlaying(playing: false)
                            return
                        }
                    }
                    if currentSegment.sectionIndex >= 0 {
                        lastSectionIndex = currentSegment.sectionIndex
                    }
                    segment = currentSegment
                    updateNowPlaying(playing: true)
                    _ = try? await controls.speechCommand("reveal", segment: currentSegment)
                    try Task.checkCancellation()
                    if self.bufferedSegments.isEmpty {
                        self.bufferedSegments = await controls.speechBatch(limit: 48)
                    }
                    switch engine {
                    case let .system(voiceID):
                        try await playSystem(currentSegment, voiceID: voiceID, rate: activeRate)
                    case .edge, .device, .instance:
                        schedulePrefetch(engine: engine, controls: controls)
                        try await playAudioSegment(currentSegment, engine: engine, rate: activeRate)
                    }
                    if !self.bufferedSegments.isEmpty {
                        candidate = self.bufferedSegments.removeFirst()
                    } else {
                        candidate = try await controls.speechCommand("next")
                    }
                }
                if current == generation { stop() }
            } catch {
                guard current == generation else { return }
                if Task.isCancelled || error is CancellationError {
                    stop()
                } else {
                    let failed = segment.map { ($0, controls.position) }
                    fail(error)
                    failedPosition = failed
                }
            }
        }
    }

    func pause() {
        guard state == .playing else { return }
        if player != nil { player?.pause() }
        else if synthesizer.isSpeaking && !synthesizer.pauseSpeaking(at: .immediate) { return }
        state = .paused
        updateNowPlaying(playing: false)
    }

    func updateConfiguration(engine: Engine, rate: Double) {
        guard state == .preparing || state == .playing || state == .paused,
              rate.isFinite, (0.5...2).contains(rate) else { return }
        let sameEngine = activeEngine?.matches(engine) ?? false
        let sameRate = abs(activeRate - rate) < 0.001
        guard !sameEngine || !sameRate else { return }

        activeRate = rate
        if sameEngine, let player {
            player.rate = Float(rate)
            if let pending = pendingRestart {
                pendingRestart = (pending.engine, rate, pending.cfi)
            }
            return
        }

        let currentTitle = bookTitle
        let currentCFI = segment?.cfi
        if state == .paused {
            activeEngine = engine
            pendingRestart = (engine, rate, currentCFI)
            return
        }
        start(engine: engine, rate: rate, title: currentTitle, fromCFI: currentCFI)
    }

    func resume() {
        guard state == .paused else { return }
        if let pending = pendingRestart {
            let currentTitle = bookTitle
            pendingRestart = nil
            start(engine: pending.engine, rate: pending.rate, title: currentTitle, fromCFI: pending.cfi)
            return
        }
        if let player {
            player.rate = Float(activeRate)
            guard player.play() else {
                fail(PlaybackError.audio)
                return
            }
        }
        else if synthesizer.isPaused { guard synthesizer.continueSpeaking() else { return } }
        state = .playing
        updateNowPlaying(playing: true)
    }

    func fail(_ error: Error) {
        stop()
        self.error = error
        state = .failed
    }

    func stop(clearReader: Bool = true) {
        generation += 1
        let wasActive = task != nil
        task?.cancel()
        task = nil
        boundaryTask?.cancel()
        boundaryTask = nil
        cancelPrefetch()
        bufferedSegments.removeAll()
        if wasActive && clearReader { controls?.command("speech", ["action": "stop"]) }
        utterance = nil
        synthesizer.stopSpeaking(at: .immediate)
        player?.stop()
        player = nil
        segment = nil
        error = nil
        failedPosition = nil
        activeEngine = nil
        pendingRestart = nil
        bookTitle = nil
        artworkImage = nil
        interruptedWhilePlaying = false
        state = .idle
        clearRemoteCommands()
        if wasActive { try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation) }
    }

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
                if self.state == .paused { self.resume() }
                else if self.state == .playing { self.pause() }
            }
            return .success
        }
        let nextToken = center.nextTrackCommand.addTarget { [weak self] _ in
            Task { @MainActor [weak self] in self?.skipNextChapter() }
            return .success
        }
        let prevToken = center.previousTrackCommand.addTarget { [weak self] _ in
            Task { @MainActor [weak self] in self?.skipPreviousChapter() }
            return .success
        }
        remoteTargets = [playToken, pauseToken, toggleToken, nextToken, prevToken]
    }

    private func clearRemoteCommands() {
        let center = MPRemoteCommandCenter.shared()
        for token in remoteTargets {
            center.playCommand.removeTarget(token)
            center.pauseCommand.removeTarget(token)
            center.togglePlayPauseCommand.removeTarget(token)
            center.nextTrackCommand.removeTarget(token)
            center.previousTrackCommand.removeTarget(token)
        }
        remoteTargets.removeAll()
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
        MPNowPlayingInfoCenter.default().playbackState = .stopped
    }

    private func updateNowPlaying(playing: Bool) {
        let center = MPNowPlayingInfoCenter.default()
        let chapter = segment?.chapter?.trimmingCharacters(in: .whitespacesAndNewlines)
            ?? controls?.position?.chapter?.trimmingCharacters(in: .whitespacesAndNewlines)
        let formatted = ReaderSystemMediaLabels.format(
            chapterOrTrack: chapter,
            bookTitle: bookTitle,
            author: bookAuthor,
            fallbackTitle: bookDockText("正在朗读")
        )
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: formatted.title,
            MPMediaItemPropertyArtist: formatted.artist,
            MPNowPlayingInfoPropertyPlaybackRate: playing ? 1.0 : 0.0
        ]
        if let image = artworkImage {
            info[MPMediaItemPropertyArtwork] = MPMediaItemArtwork(boundsSize: image.size) { _ in image }
        }
        center.nowPlayingInfo = info
        center.playbackState = playing ? .playing : .paused
    }

    private func playSystem(_ segment: Segment, voiceID: String?, rate: Double) async throws {
        while state == .paused { try await Task.sleep(for: .milliseconds(50)) }
        try Task.checkCancellation()
        let utterance = AVSpeechUtterance(string: segment.text)
        if let voiceID {
            guard let voice = AVSpeechSynthesisVoice(identifier: voiceID) else { throw PlaybackError.unavailable }
            utterance.voice = voice
        } else if let language = segment.language {
            utterance.voice = AVSpeechSynthesisVoice(language: language)
        }
        utterance.rate = min(AVSpeechUtteranceMaximumSpeechRate, max(AVSpeechUtteranceMinimumSpeechRate,
                            AVSpeechUtteranceDefaultSpeechRate * Float(activeRate)))
        self.utterance = utterance
        state = .playing
        synthesizer.speak(utterance)
        while self.utterance === utterance { try await Task.sleep(for: .milliseconds(50)) }
        try Task.checkCancellation()
        while state == .paused { try await Task.sleep(for: .milliseconds(50)) }
    }

    private func playAudioSegment(_ segment: Segment, engine: Engine, rate: Double) async throws {
        let audio = try await fetchAudioSegment(segment, engine: engine)
        try Task.checkCancellation()
        while state == .paused { try await Task.sleep(for: .milliseconds(50)) }
        try Task.checkCancellation()
        if case let .instance(server, account, _, _) = engine, server.account != account {
            throw PlaybackError.unavailable
        }
        guard let player = try? AVAudioPlayer(data: audio.data) else { throw PlaybackError.audio }
        player.enableRate = true
        player.rate = Float(activeRate)
        guard player.play() else { throw PlaybackError.audio }
        self.player = player
        state = .playing
        let text = segment.text as NSString
        var cursor = 0
        var boundaries: [(time: Double, range: NSRange)] = []
        for boundary in audio.boundaries {
            let search = NSRange(location: cursor, length: text.length - cursor)
            let range = text.range(of: boundary.text, options: [.caseInsensitive], range: search)
            guard range.location != NSNotFound else { continue }
            cursor = NSMaxRange(range)
            boundaries.append((boundary.offset / 10_000_000, range))
        }
        var index = 0
        while player.isPlaying || state == .paused {
            if case let .instance(server, account, _, _) = engine, server.account != account {
                throw PlaybackError.unavailable
            }
            if state == .playing {
                let start = index
                while index < boundaries.count && player.currentTime >= boundaries[index].time { index += 1 }
                if index > start { highlight(boundaries[index - 1].range) }
            }
            try await Task.sleep(for: .milliseconds(30))
        }
        try Task.checkCancellation()
        self.player = nil
    }

    nonisolated func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didFinish utterance: AVSpeechUtterance) {
        let id = ObjectIdentifier(utterance)
        Task { @MainActor [weak self] in
            guard let self, self.utterance.map(ObjectIdentifier.init) == id else { return }
            self.utterance = nil
        }
    }

    nonisolated func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didCancel utterance: AVSpeechUtterance) {
        let id = ObjectIdentifier(utterance)
        Task { @MainActor [weak self] in
            guard let self, self.utterance.map(ObjectIdentifier.init) == id else { return }
            stop()
        }
    }

    nonisolated func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, willSpeakRangeOfSpeechString range: NSRange,
                                       utterance: AVSpeechUtterance) {
        let id = ObjectIdentifier(utterance)
        Task { @MainActor [weak self] in
            guard let self, self.utterance.map(ObjectIdentifier.init) == id else { return }
            highlight(range)
        }
    }

    private func prefetchKey(for segment: Segment) -> String {
        "\(segment.cfi)::\(segment.text)"
    }

    private func cancelPrefetch() {
        peekTask?.cancel()
        peekTask = nil
        prefetchQueue.removeAll()
        for task in prefetchTasks.values { task.cancel() }
        prefetchTasks.removeAll()
        prefetchOrder.removeAll()
        inFlightPrefetches = 0
    }

    private func schedulePrefetch(engine: Engine, controls: ReaderControls) {
        let current = generation
        peekTask?.cancel()
        peekTask = Task { @MainActor [weak self, weak controls] in
            guard let self, let controls, !Task.isCancelled, generation == current else { return }
            let upcoming = await controls.speechPeek()
            guard !Task.isCancelled, generation == current else { return }
            let queuedKeys = Set(prefetchQueue.map(prefetchKey(for:)))
            for item in upcoming {
                let key = prefetchKey(for: item)
                if prefetchTasks[key] == nil && !queuedKeys.contains(key) {
                    prefetchQueue.append(item)
                }
            }
            pumpPrefetch(engine: engine, generation: current)
        }
    }

    private func pumpPrefetch(engine: Engine, generation targetGeneration: Int) {
        guard generation == targetGeneration else { return }
        if case .system = engine { return }
        while inFlightPrefetches < Self.maxConcurrentPrefetches, !prefetchQueue.isEmpty {
            let next = prefetchQueue.removeFirst()
            let key = prefetchKey(for: next)
            guard prefetchTasks[key] == nil else { continue }
            if case let .instance(server, account, _, _) = engine, server.account != account {
                cancelPrefetch()
                return
            }
            inFlightPrefetches += 1
            let fetchTask = Task { () throws -> InstanceSpeechAudio in
                try await Self.synthesizeAudio(text: next.text, engine: engine)
            }
            prefetchTasks[key] = fetchTask
            prefetchOrder.append(key)
            while prefetchOrder.count > Self.maxPrefetchCacheEntries {
                let evicted = prefetchOrder.removeFirst()
                prefetchTasks.removeValue(forKey: evicted)?.cancel()
            }
            Task { @MainActor [weak self] in
                _ = try? await fetchTask.value
                guard let self, self.generation == targetGeneration else { return }
                self.inFlightPrefetches = max(0, self.inFlightPrefetches - 1)
                self.pumpPrefetch(engine: engine, generation: targetGeneration)
            }
        }
    }

    private func fetchAudioSegment(_ segment: Segment, engine: Engine) async throws -> InstanceSpeechAudio {
        let key = prefetchKey(for: segment)
        prefetchQueue.removeAll { prefetchKey(for: $0) == key }
        if let prefetched = prefetchTasks.removeValue(forKey: key) {
            prefetchOrder.removeAll { $0 == key }
            if let audio = try? await prefetched.value {
                return audio
            }
            try Task.checkCancellation()
        }
        return try await Self.synthesizeAudio(text: segment.text, engine: engine)
    }

    private static func synthesizeAudio(text: String, engine: Engine) async throws -> InstanceSpeechAudio {
        switch engine {
        case .system:
            throw PlaybackError.unavailable
        case let .edge(server, account, voice):
            do {
                return try await DeviceTTSStore.shared.synthesizeEdge(text: text, voice: voice, rate: 1)
            } catch {
                try Task.checkCancellation()
                if let server, let account, server.account == account {
                    return try await server.speech(text: text, serviceID: nil, voice: voice, rate: 1, for: account)
                }
                throw error
            }
        case let .device(service, voice):
            return try await DeviceTTSStore.shared.synthesize(service: service, text: text, voice: voice, rate: 1)
        case let .instance(server, account, serviceID, voice):
            if let synced = DeviceTTSStore.shared.syncedService(forRemoteID: serviceID, account: account),
               DeviceTTSStore.shared.hasCredentials(for: synced) {
                do {
                    return try await DeviceTTSStore.shared.synthesize(service: synced, text: text, voice: voice, rate: 1)
                } catch {
                    try Task.checkCancellation()
                    if server.account == account {
                        return try await server.speech(text: text, serviceID: serviceID, voice: voice, rate: 1, for: account)
                    }
                    throw error
                }
            }
            guard server.account == account else { throw PlaybackError.unavailable }
            return try await server.speech(text: text, serviceID: serviceID, voice: voice, rate: 1, for: account)
        }
    }

    private func highlight(_ range: NSRange) {
        guard let segment else { return }
        let current = generation
        boundaryTask?.cancel()
        boundaryTask = Task { [weak self] in
            guard let self, !Task.isCancelled, generation == current else { return }
            _ = try? await controls?.speechCommand("boundary", segment: segment, range: range)
        }
    }
}
