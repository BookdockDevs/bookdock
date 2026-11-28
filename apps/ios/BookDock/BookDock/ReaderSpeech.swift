import AVFoundation
import Combine

@MainActor
final class ReaderSpeech: NSObject, ObservableObject, AVSpeechSynthesizerDelegate {
    struct Segment {
        let text: String
        let cfi: String
        let language: String?
    }

    enum Engine {
        case system(voiceID: String?)
        case edge(server: BookDockServer, account: ServerAccount, voice: String?)
        case instance(server: BookDockServer, account: ServerAccount, serviceID: String, voice: String?)
    }

    enum State: Equatable { case idle, preparing, playing, paused, failed }

    @Published private(set) var state: State = .idle
    @Published private(set) var segment: Segment?
    private(set) var error: Error?
    private weak var controls: ReaderControls?
    private let synthesizer = AVSpeechSynthesizer()
    private var task: Task<Void, Never>?
    private var player: AVAudioPlayer?
    private var utterance: AVSpeechUtterance?
    private var generation = 0

    init(controls: ReaderControls) {
        self.controls = controls
        super.init()
        synthesizer.delegate = self
    }

    static func systemVoices() -> [AVSpeechSynthesisVoice] { AVSpeechSynthesisVoice.speechVoices() }

    func start(engine: Engine = .system(voiceID: nil), rate: Double = 1) {
        guard let controls, controls.ready, rate.isFinite, (0.5...2).contains(rate) else { return }
        stop()
        let current = generation
        error = nil
        state = .preparing
        task = Task { [weak self, weak controls] in
            guard let self, let controls else { return }
            let audioSession = AVAudioSession.sharedInstance()
            do {
                try audioSession.setCategory(.playback, mode: .spokenAudio)
                try audioSession.setActive(true)
                var candidate = try await controls.speechCommand("start")
                while let currentSegment = candidate {
                    try Task.checkCancellation()
                    segment = currentSegment
                    _ = try await controls.speechCommand("reveal", segment: currentSegment)
                    try Task.checkCancellation()
                    switch engine {
                    case let .system(voiceID):
                        try await playSystem(currentSegment, voiceID: voiceID, rate: rate)
                    case let .edge(server, account, voice):
                        try await playInstance(currentSegment, server: server, account: account, serviceID: nil, voice: voice, rate: rate)
                    case let .instance(server, account, serviceID, voice):
                        try await playInstance(currentSegment, server: server, account: account, serviceID: serviceID, voice: voice, rate: rate)
                    }
                    state = .preparing
                    candidate = try await controls.speechCommand("next")
                }
                if current == generation { stop() }
            } catch {
                guard current == generation else { return }
                stop()
                if !Task.isCancelled || !(error is CancellationError) {
                    self.error = error
                    state = .failed
                }
            }
        }
    }

    func pause() {
        guard state == .playing else { return }
        state = .paused
        if player != nil { player?.pause() }
        else { synthesizer.pauseSpeaking(at: .immediate) }
    }

    func resume() {
        guard state == .paused else { return }
        if let player { guard player.play() else { return } }
        else if synthesizer.isPaused { guard synthesizer.continueSpeaking() else { return } }
        state = .playing
    }

    func stop(clearReader: Bool = true) {
        generation += 1
        let wasActive = task != nil
        task?.cancel()
        task = nil
        if wasActive && clearReader { controls?.command("speech", ["action": "stop"]) }
        utterance = nil
        synthesizer.stopSpeaking(at: .immediate)
        player?.stop()
        player = nil
        segment = nil
        state = .idle
        if wasActive { try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation) }
    }

    private func playSystem(_ segment: Segment, voiceID: String?, rate: Double) async throws {
        let utterance = AVSpeechUtterance(string: segment.text)
        if let voiceID {
            guard let voice = AVSpeechSynthesisVoice(identifier: voiceID) else { throw ReaderServiceError.unavailable }
            utterance.voice = voice
        } else if let language = segment.language {
            utterance.voice = AVSpeechSynthesisVoice(language: language)
        }
        utterance.rate = min(AVSpeechUtteranceMaximumSpeechRate, max(AVSpeechUtteranceMinimumSpeechRate,
                            AVSpeechUtteranceDefaultSpeechRate * Float(rate)))
        self.utterance = utterance
        state = .playing
        synthesizer.speak(utterance)
        while self.utterance === utterance { try await Task.sleep(for: .milliseconds(50)) }
        try Task.checkCancellation()
        while state == .paused { try await Task.sleep(for: .milliseconds(50)) }
    }

    private func playInstance(_ segment: Segment, server: BookDockServer, account: ServerAccount, serviceID: String?,
                              voice: String?, rate: Double) async throws {
        guard server.account == account else { throw ReaderServiceError.unavailable }
        let audio = try await server.speech(text: segment.text, serviceID: serviceID, voice: voice, rate: rate)
        try Task.checkCancellation()
        guard server.account == account else { throw ReaderServiceError.unavailable }
        let player = try AVAudioPlayer(data: audio.data)
        guard player.play() else { throw ReaderServiceError.invalidResponse }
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
            if state == .playing && index < boundaries.count && player.currentTime >= boundaries[index].time {
                highlight(boundaries[index].range)
                index += 1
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

    private func highlight(_ range: NSRange) {
        guard let segment else { return }
        let current = generation
        Task { [weak self] in
            guard let self, generation == current else { return }
            _ = try? await controls?.speechCommand("boundary", segment: segment, range: range)
        }
    }
}
