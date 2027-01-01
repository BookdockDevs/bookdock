import Metal
import UIKit
import UIKit.UIGestureRecognizerSubclass
import WebKit

@MainActor
final class ReaderContainerView: UIView {
    let webView: WKWebView
    let snapshotCover: UIImageView
    let curlView: PageCurlMetalView
    var onBoundsChanged: (() -> Void)?
    private var lastBoundsSize: CGSize = .zero

    init(webView: WKWebView) {
        self.webView = webView
        self.snapshotCover = UIImageView(frame: .zero)
        self.curlView = PageCurlMetalView(frame: .zero)
        super.init(frame: .zero)

        backgroundColor = .clear
        clipsToBounds = true

        webView.translatesAutoresizingMaskIntoConstraints = false
        addSubview(webView)

        snapshotCover.contentMode = .scaleToFill
        snapshotCover.isUserInteractionEnabled = false
        snapshotCover.isHidden = true
        snapshotCover.translatesAutoresizingMaskIntoConstraints = false
        addSubview(snapshotCover)

        curlView.translatesAutoresizingMaskIntoConstraints = false
        addSubview(curlView)

        NSLayoutConstraint.activate([
            webView.leadingAnchor.constraint(equalTo: leadingAnchor),
            webView.trailingAnchor.constraint(equalTo: trailingAnchor),
            webView.topAnchor.constraint(equalTo: topAnchor),
            webView.bottomAnchor.constraint(equalTo: bottomAnchor),

            snapshotCover.leadingAnchor.constraint(equalTo: leadingAnchor),
            snapshotCover.trailingAnchor.constraint(equalTo: trailingAnchor),
            snapshotCover.topAnchor.constraint(equalTo: topAnchor),
            snapshotCover.bottomAnchor.constraint(equalTo: bottomAnchor),

            curlView.leadingAnchor.constraint(equalTo: leadingAnchor),
            curlView.trailingAnchor.constraint(equalTo: trailingAnchor),
            curlView.topAnchor.constraint(equalTo: topAnchor),
            curlView.bottomAnchor.constraint(equalTo: bottomAnchor),
        ])
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        if bounds.size != lastBoundsSize {
            lastBoundsSize = bounds.size
            onBoundsChanged?()
        }
    }
}

@MainActor
private final class PageCurlDragRecognizer: UIGestureRecognizer {
    private let slop: CGFloat = 5
    private var touch: UITouch?
    private(set) var origin = CGPoint.zero
    private(set) var displacement = CGPoint.zero
    private(set) var direction: CGFloat = 0
    private(set) var velocityX: CGFloat = 0
    private(set) var reversed = false
    private var reversalAnchor: CGFloat = 0
    private var lastTimestamp: TimeInterval = 0

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent) {
        guard touch == nil, touches.count == 1, let first = touches.first, let view else {
            endTracking()
            return
        }
        touch = first
        origin = first.location(in: view)
        lastTimestamp = first.timestamp
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent) {
        guard let touch, touches.contains(touch), let view else { return }
        record(event.coalescedTouches(for: touch)?.last ?? touch, in: view)
        if state == .possible {
            let dx = displacement.x
            let dy = displacement.y
            guard hypot(dx, dy) >= slop else { return }
            if abs(dx) >= abs(dy) * 0.75 {
                direction = dx > 0 ? 1 : -1
            } else {
                let width = view.bounds.width
                let height = view.bounds.height
                let fromCorner = (origin.y < height * 0.30 && dy > 0)
                    || (origin.y > height * 0.70 && dy < 0)
                if fromCorner, origin.x > width * 0.68, dx < -1 {
                    direction = -1
                } else if fromCorner, origin.x < width * 0.32, dx > 1 {
                    direction = 1
                } else {
                    if hypot(dx, dy) >= 12 { state = .failed }
                    return
                }
            }
            trackReversal()
            state = .began
        } else {
            trackReversal()
            state = .changed
        }
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent) {
        guard let touch, touches.contains(touch), let view else { return }
        record(touch, in: view)
        if state == .possible {
            let width = view.bounds.width
            let outwardRight = origin.x > width * 0.75 && (displacement.x > 1.5 || velocityX > 80)
            let outwardLeft = origin.x < width * 0.25 && (displacement.x < -1.5 || velocityX < -80)
            if outwardRight || outwardLeft {
                // Swallow short outward edge swipes so they do not fall through to the opposite-direction tap zone.
                direction = 0
                state = .ended
                return
            }
            state = .failed
        } else {
            trackReversal()
            state = .ended
        }
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent) {
        endTracking()
    }

    override func reset() {
        super.reset()
        touch = nil
        displacement = .zero
        velocityX = 0
        direction = 0
        reversed = false
        reversalAnchor = 0
    }

    private func endTracking() {
        state = state == .possible ? .failed : .cancelled
    }

    private func trackReversal() {
        let travel = displacement.x * direction
        if reversed {
            reversalAnchor = min(reversalAnchor, travel)
            guard travel - reversalAnchor >= slop else { return }
        } else {
            reversalAnchor = max(reversalAnchor, travel)
            guard reversalAnchor - travel >= slop else { return }
        }
        reversed.toggle()
        reversalAnchor = travel
    }

    private func record(_ touch: UITouch, in view: UIView) {
        let point = touch.location(in: view)
        let dx = point.x - origin.x
        let elapsed = touch.timestamp - lastTimestamp
        if elapsed > 0.001 {
            let change = dx - displacement.x
            if change != 0 || elapsed > 0.035 {
                velocityX = change / elapsed
            }
        }
        displacement = CGPoint(x: dx, y: point.y - origin.y)
        lastTimestamp = touch.timestamp
    }
}

@MainActor
final class PageCurlHostController: NSObject, UIGestureRecognizerDelegate {
    enum TurnDirection: String {
        case next
        case previous

        var offset: Int { self == .next ? 1 : -1 }
    }

    private struct Turn {
        let id = UUID()
        let sourcePage: String
        let sourceVisit: Int
        let direction: TurnDirection
        let travelSign: CGFloat
        let automatic: Bool
        let completion: ((Bool) -> Void)?
        var grabX: Float? = nil
        let grabY: Float
        var travel: CGFloat = 0
        var lift: CGFloat = 0
        var isVisible = false
        var settling = false
        var committing = false
        var destinationPresented = false
        var animationFinished = false

        func pose(in size: CGSize) -> PageCurlMesh.Pose {
            PageCurlMesh.dragPose(
                travel: Double(travel), lift: Double(lift), grabX: grabX, grabY: grabY,
                width: Double(max(1, size.width)), height: Double(max(1, size.height)),
                returning: direction == .previous
            )
        }

        func shouldCommit(velocity: CGFloat, width: CGFloat) -> Bool {
            let speed = velocity * travelSign
            let threshold = min(100, max(38, width * 0.18))
            return travel >= 12 && speed > -280
                && (travel >= threshold || travel + max(0, speed) * 0.14 >= threshold)
        }
    }

    private struct AdjacentTexture {
        let page: String
        let texture: MTLTexture
    }

    private enum NeighborCapture {
        case unavailable
        case retry
        case captured(page: String, image: CGImage)
    }

    private struct CommittedPage {
        let page: String
        let visit: Int
    }

    private weak var container: ReaderContainerView?
    private weak var controls: ReaderControls?
    private var dragGesture: PageCurlDragRecognizer?

    private var isEnabled = false
    var isReduceMotion = false
    var isChromeVisible = false
    var isActive = true
    var isRTL = false
    var atStart = false
    private var page: String?
    private(set) var visit = 0

    private var turn: Turn?
    private var turnTask: Task<Void, Never>?
    private var warmupTask: Task<Void, Never>?
    private var previewTask: Task<NeighborCapture, Never>?
    private var previewOffset: Int?
    private var cacheGeneration = 0
    private var prewarmSuspended = false
    private var annotationsUpdating = false
    private var appearanceUpdating = false
    private var currentTexture: MTLTexture?
    private var adjacentTextures: [Int: AdjacentTexture] = [:]
    private var unavailableOffsets: Set<Int> = []
    private var preferredDirection: TurnDirection = .next

    var isAvailable: Bool { container?.curlView.isMetalAvailable == true }

    private var usesCurlGestures: Bool {
        isEnabled && !isReduceMotion && isAvailable && controls?.layout?.scrolling == false
    }

    var canUseCurl: Bool {
        guard usesCurlGestures, isActive, !isChromeVisible, page != nil, let controls else { return false }
        return controls.ready && controls.selection == nil && !controls.footnoteOpen
            && !controls.navigationActive && !controls.sectionLoading
    }

    func setEnabled(_ enabled: Bool) {
        guard isEnabled != enabled else { return }
        if !enabled { cancelActiveTurn() }
        isEnabled = enabled
        container?.curlView.setEnabled(enabled)
        syncScrollViewLock()
    }

    private func syncScrollViewLock() {
        guard let webView = container?.webView else { return }
        webView.scrollView.isScrollEnabled = !usesCurlGestures
        webView.scrollView.bounces = !usesCurlGestures
    }

    func attach(to container: ReaderContainerView, controls: ReaderControls) {
        self.container = container
        self.controls = controls
        let drag = PageCurlDragRecognizer(target: self, action: #selector(handleDrag(_:)))
        drag.cancelsTouchesInView = true
        drag.delegate = self
        container.addGestureRecognizer(drag)
        dragGesture = drag
        syncScrollViewLock()
        container.onBoundsChanged = { [weak self] in
            self?.cancelActiveTurn()
            self?.schedulePrewarm()
        }
        NotificationCenter.default.addObserver(
            self, selector: #selector(clearCacheOnMemoryWarning),
            name: UIApplication.didReceiveMemoryWarningNotification, object: nil
        )
    }

    func detach() {
        NotificationCenter.default.removeObserver(self, name: UIApplication.didReceiveMemoryWarningNotification, object: nil)
        cancelActiveTurn()
        if let container {
            container.webView.scrollView.isScrollEnabled = true
            container.webView.scrollView.bounces = true
            if let dragGesture { container.removeGestureRecognizer(dragGesture) }
            container.onBoundsChanged = nil
        }
        dragGesture = nil
        container = nil
        controls = nil
    }

    func cancelActiveTurn() {
        turnTask?.cancel()
        turnTask = nil
        let completion = turn?.completion
        turn = nil
        container?.curlView.stopAndClear()
        clearCache()
        completion?(true)
    }

    private func clearCache() {
        cacheGeneration += 1
        cancelPrewarm()
        currentTexture = nil
        adjacentTextures.removeAll()
        unavailableOffsets.removeAll()
    }

    private func cancelPrewarm() {
        warmupTask?.cancel()
        previewTask?.cancel()
    }

    @objc private func clearCacheOnMemoryWarning() {
        prewarmSuspended = true
        clearCache()
    }

    func positionDidChange(page: String?, visit: Int, atStart: Bool, positionChanged: Bool = false) {
        guard visit >= self.visit else { return }
        let pageChanged = self.page != page || self.visit != visit
        self.page = page
        self.visit = visit
        self.atStart = atStart
        // The committed turn adopts its own destination after WebKit presents it.
        guard turn?.committing != true else { return }
        if pageChanged {
            prewarmSuspended = false
            cancelActiveTurn()
            schedulePrewarm()
        } else if positionChanged {
            renderedPageDidChange()
        }
    }

    func renderedPageDidChange() {
        // The visible sheet keeps its own textures until the gesture settles.
        // New captures and the next turn must use the updated live page.
        clearCache()
        schedulePrewarm()
    }

    func setAnnotationsUpdating(_ updating: Bool) {
        annotationsUpdating = updating
        renderedPageDidChange()
    }

    func setAppearanceUpdating(_ updating: Bool) {
        guard updating || appearanceUpdating else { return }
        appearanceUpdating = updating
        if updating {
            clearCache()
        } else {
            renderedPageDidChange()
        }
    }

    private var prewarmOffsets: [Int] {
        let offsets: [Int]
        if let turn, !turn.destinationPresented {
            guard !turn.settling, !turn.isVisible else { return [] }
            offsets = [turn.direction.offset]
        } else {
            let step = preferredDirection.offset
            offsets = [step, -step, 2 * step, -2 * step]
        }
        return offsets.filter { offset in
            !isBoundary(offset > 0 ? .next : .previous)
                && adjacentTextures[offset] == nil && !unavailableOffsets.contains(offset)
        }
    }

    func schedulePrewarm() {
        guard !prewarmSuspended, !annotationsUpdating, !appearanceUpdating, canUseCurl, warmupTask == nil, let container, let page,
              container.bounds.width > 0, container.bounds.height > 0,
              !prewarmOffsets.isEmpty || (currentTexture == nil && turn?.settling != true) else { return }

        let generation = cacheGeneration
        warmupTask = Task { @MainActor [weak self, weak container] in
            guard let self else { return }
            defer {
                self.warmupTask = nil
                if self.cacheGeneration != generation || Task.isCancelled { self.schedulePrewarm() }
            }
            guard let container, !Task.isCancelled, self.canUseCurl else { return }
            guard let cover = await self.captureCurrent(in: container, page: page, generation: generation) else { return }
            if self.turn?.sourcePage == page { self.showScene(in: container) }
            for attempt in 0..<2 {
                var shouldRetry = false
                for offset in self.prewarmOffsets {
                    guard !Task.isCancelled, self.canUseCurl, self.cacheGeneration == generation else { return }
                    guard self.prewarmOffsets.contains(offset) else { continue }
                    let result = await self.captureNeighbor(offset, from: page, cover: cover, in: container)
                    guard !Task.isCancelled, self.cacheGeneration == generation else { return }
                    switch result {
                    case .unavailable:
                        self.unavailableOffsets.insert(offset)
                    case .retry:
                        shouldRetry = true
                    case let .captured(destination, image):
                        guard let texture = await container.curlView.makeTextureAsync(from: image),
                              !Task.isCancelled, self.cacheGeneration == generation else { continue }
                        self.adjacentTextures[offset] = AdjacentTexture(page: destination, texture: texture)
                        if let turn = self.turn, turn.sourcePage == page {
                            self.showScene(in: container)
                        }
                    }
                }
                guard attempt == 0, shouldRetry, !self.prewarmOffsets.isEmpty else { break }
                try? await Task.sleep(for: .milliseconds(100))
            }
        }
    }

    private func captureNeighbor(
        _ offset: Int, from page: String, cover: UIImage, in container: ReaderContainerView
    ) async -> NeighborCapture {
        let task = Task { @MainActor [self] () -> NeighborCapture in
            guard !Task.isCancelled else { return .retry }
            container.snapshotCover.image = cover
            container.snapshotCover.isHidden = false
            defer {
                container.snapshotCover.isHidden = true
                container.snapshotCover.image = nil
            }

            let result = await preview(offset, from: page, in: container.webView)
            if result as? Bool == false { return .unavailable }
            let destination = result as? String
            var image: CGImage?
            if destination != nil, !Task.isCancelled {
                await waitForPresentation(container.webView)
                if !Task.isCancelled { image = await snapshot(container.webView)?.cgImage }
            }
            // Finish restoring the live page even if the foreground turn cancelled the capture.
            let restored = await restorePreview(in: container.webView)
            if destination != nil || restored != nil { await waitForPresentation(container.webView) }
            guard let destination, let image, restored?["capturedPage"] == destination,
                  restored?["restoredPage"] == page else { return .retry }
            return .captured(page: destination, image: image)
        }
        previewTask = task
        previewOffset = offset
        let result = await task.value
        previewTask = nil
        previewOffset = nil
        return result
    }

    private func captureCurrent(in container: ReaderContainerView, page: String, generation: Int) async -> UIImage? {
        guard let image = await snapshot(container.webView), let cgImage = image.cgImage,
              await livePage(in: container.webView) == page,
              !Task.isCancelled, cacheGeneration == generation else { return nil }
        if currentTexture == nil {
            guard let texture = await container.curlView.makeTextureAsync(from: cgImage),
                  !Task.isCancelled, cacheGeneration == generation else { return nil }
            currentTexture = texture
        }
        return image
    }

    private func isBoundary(_ direction: TurnDirection) -> Bool {
        direction == .next ? controls?.atBookEnd == true : atStart
    }

    private func travelSign(for direction: TurnDirection) -> CGFloat {
        (direction == .next) == isRTL ? 1 : -1
    }

    func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
        guard let drag = dragGesture, gestureRecognizer === drag, canUseCurl else { return false }
        if drag.direction == 0 { return true }
        guard turn == nil || turn?.destinationPresented == true else { return false }
        return !isBoundary(drag.direction == travelSign(for: .next) ? .next : .previous)
    }

    @objc private func handleDrag(_ gesture: PageCurlDragRecognizer) {
        guard let container, gesture.direction != 0 else { return }
        switch gesture.state {
        case .began:
            guard let page else { return }
            prewarmSuspended = false
            if let turn { complete(turn, in: container) }
            let direction: TurnDirection = gesture.direction == travelSign(for: .next) ? .next : .previous
            let originX = min(1, max(0, gesture.origin.x / max(1, container.bounds.width)))
            var drag = Turn(
                sourcePage: page, sourceVisit: visit, direction: direction, travelSign: travelSign(for: direction),
                automatic: false, completion: nil,
                grabX: Float(isRTL ? 1 - originX : originX),
                grabY: Float(gesture.origin.y / max(1, container.bounds.height))
            )
            drag.travel = gesture.displacement.x * drag.travelSign
            drag.lift = gesture.displacement.y
            turn = drag
            if showScene(in: container) {
                cancelPrewarm()
            } else {
                if let previewOffset, previewOffset != direction.offset { cancelPrewarm() }
                schedulePrewarm()
            }
        case .changed, .ended:
            guard var drag = turn, !drag.settling else { return }
            drag.travel = gesture.displacement.x * drag.travelSign
            drag.lift = gesture.displacement.y
            turn = drag
            if drag.isVisible {
                container.curlView.updatePose(drag.pose(in: container.bounds.size))
            }
            if gesture.state == .ended {
                let commit = !gesture.reversed
                    && drag.shouldCommit(velocity: gesture.velocityX, width: container.bounds.width)
                settle(commit: commit, in: container)
            }
        case .cancelled, .failed:
            if turn != nil, turn?.settling == false { settle(commit: false, in: container) }
        default:
            break
        }
    }

    func performAnimatedTurn(direction: TurnDirection, completion: ((Bool) -> Void)? = nil) -> Bool {
        // A curl in flight owns page input even while its WebKit commit
        // temporarily reports navigation or section loading.
        if let turn {
            guard turn.destinationPresented, let container else {
                completion?(true)
                return true
            }
            complete(turn, in: container)
        }
        guard canUseCurl, let container, let page else { return false }
        if isBoundary(direction) {
            completion?(true)
            return true
        }
        let tap = Turn(
            sourcePage: page, sourceVisit: visit, direction: direction, travelSign: travelSign(for: direction),
            automatic: completion != nil, completion: completion, grabY: 0.72
        )
        prewarmSuspended = false
        turn = tap
        showScene(in: container)
        settle(commit: true, in: container)
        return true
    }

    @discardableResult
    private func showScene(in container: ReaderContainerView) -> Bool {
        guard var turn, !turn.settling, !turn.isVisible, let currentTexture,
              let adjacent = adjacentTextures[turn.direction.offset]?.texture else { return false }
        let curl = container.curlView
        let background = ReaderControls.Layout.uiColor(controls?.layout?.values["background"])
        curl.configureTheme(backgroundColor: background)
        curl.startScene(
            current: currentTexture, adjacent: adjacent,
            mirrored: isRTL, returning: turn.direction == .previous, pose: turn.pose(in: container.bounds.size)
        )
        turn.isVisible = true
        self.turn = turn
        return true
    }

    private func settle(commit: Bool, in container: ReaderContainerView) {
        guard var turn, !turn.settling else { return }
        turn.settling = true
        self.turn = turn
        turnTask?.cancel()

        if !commit {
            animate(turn, to: 0, in: container)
            return
        }

        cancelPrewarm()
        let id = turn.id
        let startedAnimation = turn.isVisible && adjacentTextures[turn.direction.offset] != nil
        if startedAnimation {
            animate(turn, to: 1, in: container)
        }
        turnTask = Task { @MainActor [weak self, weak container] in
            guard let self, let container else { return }
            _ = await self.previewTask?.value
            guard !Task.isCancelled, self.turn?.id == id else { return }
            self.turn?.committing = true
            let committed = await self.commit(turn, in: container.webView)
            guard !Task.isCancelled, self.turn?.id == id else { return }
            guard let committed else {
                self.clearCache()
                self.animate(turn, to: 0, in: container)
                return
            }

            let generation = self.cacheGeneration
            let step = turn.direction.offset
            let cached = self.adjacentTextures[step]
            let destination = cached?.page == committed.page ? cached?.texture : nil
            let animateWithCache = turn.isVisible && destination != nil
            if animateWithCache, !startedAnimation { self.animate(turn, to: 1, in: container) }
            await self.waitForPresentation(container.webView)
            guard !Task.isCancelled, self.turn?.id == id else { return }
            guard self.visit <= committed.visit else {
                self.cancelActiveTurn()
                self.schedulePrewarm()
                return
            }
            let renderMatches = self.cacheGeneration == generation
            let outgoing = renderMatches ? self.currentTexture : nil
            let neighbors = renderMatches && destination != nil ? self.adjacentTextures : [:]
            self.clearCache()
            self.page = committed.page
            self.visit = committed.visit
            self.preferredDirection = turn.direction
            self.currentTexture = renderMatches ? destination : nil
            for (offset, frame) in neighbors {
                let relative = offset - step
                if relative != 0, abs(relative) <= 2 { self.adjacentTextures[relative] = frame }
            }
            if let outgoing {
                self.adjacentTextures[-step] = AdjacentTexture(page: turn.sourcePage, texture: outgoing)
            }
            self.turn?.destinationPresented = true
            if !renderMatches || !animateWithCache || self.turn?.animationFinished == true {
                self.complete(turn, in: container)
            } else {
                self.schedulePrewarm()
            }
        }
    }

    private func animate(_ turn: Turn, to progress: Float, in container: ReaderContainerView) {
        let finish: () -> Void = { [weak self, weak container] in
            guard let self, let container, self.turn?.id == turn.id else { return }
            self.turn?.animationFinished = true
            if progress == 0 || self.turn?.destinationPresented == true { self.complete(turn, in: container) }
        }
        if turn.isVisible {
            let drag = turn.pose(in: container.bounds.size).displacement
            let remaining: Float
            if turn.direction == .previous {
                let endpoint: Float = progress == 0 ? PageCurlMesh.hiddenReturningDisplacement : 0
                remaining = min(1, hypot(drag.x - endpoint, drag.y))
            } else {
                remaining = progress == 0 ? min(1, hypot(drag.x, drag.y)) : max(0, 1 - drag.x)
            }
            container.curlView.animateTo(
                commit: progress != 0, duration: max(0.14, 0.26 * Double(remaining)), completion: finish
            )
        } else {
            finish()
        }
    }

    private func complete(_ turn: Turn, in container: ReaderContainerView) {
        container.curlView.stopAndClear()
        self.turn = nil
        turnTask = nil
        schedulePrewarm()
        turn.completion?(true)
    }

    private func waitForPresentation(_ webView: WKWebView) async {
        let config = WKSnapshotConfiguration()
        config.rect = CGRect(x: 0, y: 0, width: 1, height: 1)
        config.snapshotWidth = 1
        config.afterScreenUpdates = true
        _ = try? await webView.takeSnapshot(configuration: config)
    }

    private func snapshot(_ webView: WKWebView) async -> UIImage? {
        let config = WKSnapshotConfiguration()
        config.rect = webView.bounds
        config.afterScreenUpdates = true
        return try? await webView.takeSnapshot(configuration: config)
    }

    private func livePage(in webView: WKWebView) async -> String? {
        let result = try? await webView.evaluateJavaScript("window.bookdockReader?.curlPageKey()")
        return result as? String
    }

    private func preview(_ offset: Int, from page: String, in webView: WKWebView) async -> Any? {
        try? await webView.callAsyncJavaScript(
            "return await window.bookdockReader?.curlPreviewBegin(offset, sourcePage)",
            arguments: ["offset": offset, "sourcePage": page], in: nil, contentWorld: .page
        )
    }

    private func restorePreview(in webView: WKWebView) async -> [String: String]? {
        let result = try? await webView.callAsyncJavaScript(
            "return await window.bookdockReader?.curlPreviewEnd()",
            arguments: [:], in: nil, contentWorld: .page
        )
        return result as? [String: String]
    }

    private func commit(_ turn: Turn, in webView: WKWebView) async -> CommittedPage? {
        let result = try? await webView.callAsyncJavaScript(
            "return await window.bookdockReader?.curlTurn(direction, automatic, sourcePage, sourceVisit)",
            arguments: [
                "direction": turn.direction.rawValue, "automatic": turn.automatic,
                "sourcePage": turn.sourcePage, "sourceVisit": turn.sourceVisit,
            ],
            in: nil, contentWorld: .page
        )
        guard let fields = result as? [String: Any], let page = fields["page"] as? String,
              let visit = fields["visit"] as? Int else { return nil }
        return CommittedPage(page: page, visit: visit)
    }
}
