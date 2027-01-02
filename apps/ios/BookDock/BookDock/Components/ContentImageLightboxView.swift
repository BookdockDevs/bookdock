import ImageIO
import Photos
import SwiftUI
import UIKit

nonisolated struct ReaderPublicationImage: Identifiable, @unchecked Sendable {
    let id = UUID()
    let image: UIImage
    let data: Data
    let mimeType: String
    let alt: String
    let title: String
    let sectionIndex: Int
    let sourceRect: CGRect?

    var caption: String? {
        let primary = alt.trimmingCharacters(in: .whitespacesAndNewlines)
        if !primary.isEmpty { return primary }
        let fallback = title.trimmingCharacters(in: .whitespacesAndNewlines)
        return fallback.isEmpty ? nil : fallback
    }

    func suggestedFileName(bookTitle: String?) -> String {
        ReaderImageActions.formatFileName(
            bookTitle: bookTitle,
            alt: alt,
            title: title,
            sectionIndex: sectionIndex,
            mimeType: mimeType
        )
    }

    nonisolated static func decode(
        base64: String,
        mimeType: String,
        alt: String,
        title: String,
        sectionIndex: Int,
        sourceRect: CGRect? = nil,
        maxPixelSize: Int = 4096
    ) -> ReaderPublicationImage? {
        guard let data = Data(base64Encoded: base64, options: .ignoreUnknownCharacters),
              !data.isEmpty,
              let source = CGImageSourceCreateWithData(data as CFData, nil) else {
            return nil
        }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: maxPixelSize,
        ]
        guard let cgImage = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
                ?? CGImageSourceCreateImageAtIndex(source, 0, nil) else {
            return nil
        }
        return ReaderPublicationImage(
            image: UIImage(cgImage: cgImage),
            data: data,
            mimeType: mimeType,
            alt: alt,
            title: title,
            sectionIndex: sectionIndex,
            sourceRect: sourceRect
        )
    }
}

enum ReaderImageSaveOutcome: Sendable {
    case saved
    case permissionDenied
    case failed(String)
}

enum ReaderImageActions {
    nonisolated static func fileExtension(for mimeType: String?) -> String {
        switch (mimeType ?? "").lowercased() {
        case "image/jpeg", "image/jpg": return "jpg"
        case "image/png": return "png"
        case "image/webp": return "webp"
        case "image/gif": return "gif"
        case "image/avif": return "avif"
        default: return "png"
        }
    }

    nonisolated static func formatFileName(
        bookTitle: String?,
        alt: String,
        title: String,
        sectionIndex: Int,
        mimeType: String?
    ) -> String {
        func sanitize(_ raw: String) -> String {
            let invalid = CharacterSet(charactersIn: "\\/:*?\"<>|")
            let cleaned = raw.components(separatedBy: invalid).joined()
            return cleaned
                .replacingOccurrences(of: #"\s+"#, with: "_", options: .regularExpression)
                .trimmingCharacters(in: .whitespacesAndNewlines)
        }

        let bookPart = bookTitle.map(sanitize) ?? ""
        let rawLabel = alt.isEmpty ? title : alt
        let isCover = sectionIndex == 0 || rawLabel.range(of: #"cover|封面|titlepage"#, options: [.regularExpression, .caseInsensitive]) != nil
        var labelPart = sanitize(rawLabel)
        if labelPart.range(of: #"^(image|img|pic|picture|cover|bookdock-image)$"#, options: [.regularExpression, .caseInsensitive]) != nil {
            labelPart = ""
        }

        var parts: [String] = []
        if !bookPart.isEmpty { parts.append(bookPart) }
        if isCover {
            parts.append(labelPart.isEmpty || labelPart == "封面" ? "封面" : "封面_\(labelPart)")
        } else if !labelPart.isEmpty {
            parts.append(labelPart)
        } else {
            parts.append("插图_\(max(1, sectionIndex + 1))")
        }

        let base = String(parts.joined(separator: "_").prefix(80))
        let safeBase = base.isEmpty ? "bookdock_image" : base
        return "\(safeBase).\(fileExtension(for: mimeType))"
    }

    static func saveToPhotos(data: Data?, image: UIImage) async -> ReaderImageSaveOutcome {
        let status = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
        guard status == .authorized || status == .limited else {
            return .permissionDenied
        }
        let payload = data ?? image.pngData()
        guard let payload, !payload.isEmpty else {
            return .failed(bookDockText("保存图片失败"))
        }
        do {
            try await PHPhotoLibrary.shared().performChanges {
                let request = PHAssetCreationRequest.forAsset()
                request.addResource(with: .photo, data: payload, options: nil)
            }
            return .saved
        } catch {
            return .failed(error.localizedDescription)
        }
    }

    static func copyToPasteboard(_ image: UIImage) {
        UIPasteboard.general.image = image
    }

    static func writeTemporaryShareFile(
        data: Data?,
        image: UIImage,
        mimeType: String?,
        fileName: String?
    ) throws -> URL {
        let payload: Data
        let ext: String
        if let data, !data.isEmpty {
            payload = data
            ext = fileExtension(for: mimeType)
        } else if let png = image.pngData() {
            payload = png
            ext = "png"
        } else {
            throw ReaderServiceError.invalidInput
        }
        let dir = FileManager.default.temporaryDirectory.appending(path: "BookDockImageShare", directoryHint: .isDirectory)
        try? FileManager.default.removeItem(at: dir)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let name = (fileName?.isEmpty == false ? fileName! : "bookdock_image.\(ext)")
        let url = dir.appending(component: name)
        try payload.write(to: url, options: .atomic)
        return url
    }
}

struct ContentImageLightboxView: View {
    private enum PresentationPhase {
        case opening
        case open
        case closing
    }

    let image: UIImage
    let imageData: Data?
    let mimeType: String?
    let caption: String?
    let suggestedFileName: String?
    let sourceRect: CGRect?
    let onToast: ((ToastMessage.Style, String) -> Void)?
    let onDismiss: (() -> Void)?

    @Environment(\.dismiss) private var environmentDismiss
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var phase: PresentationPhase
    @State private var interactiveReady: Bool
    @State private var showsControls = true
    @State private var saving = false
    @State private var justCopied = false
    @State private var dragOffset: CGSize = .zero
    @State private var localToast: ToastMessage?
    @State private var localToastTask: Task<Void, Never>?
    @State private var shareFileURL: ReaderImageShareFile?
    @State private var transitionTask: Task<Void, Never>?

    init(
        image: UIImage,
        imageData: Data? = nil,
        mimeType: String? = nil,
        caption: String? = nil,
        suggestedFileName: String? = nil,
        sourceRect: CGRect? = nil,
        onToast: ((ToastMessage.Style, String) -> Void)? = nil,
        onDismiss: (() -> Void)? = nil
    ) {
        self.image = image
        self.imageData = imageData
        self.mimeType = mimeType
        self.caption = caption
        self.suggestedFileName = suggestedFileName
        self.sourceRect = sourceRect
        self.onToast = onToast
        self.onDismiss = onDismiss
        let usesHeroOverlay = onDismiss != nil
        _phase = State(initialValue: usesHeroOverlay ? .opening : .open)
        _interactiveReady = State(initialValue: !usesHeroOverlay)
    }

    private var dragProgress: CGFloat {
        min(1, max(0, dragOffset.height / 240))
    }

    private var backdropOpacity: Double {
        switch phase {
        case .opening, .closing: return 0
        case .open: return Double(max(0.15, 1 - dragProgress * 0.85))
        }
    }

    private var dragScale: CGFloat {
        max(0.76, 1 - dragProgress * 0.24)
    }

    var body: some View {
        GeometryReader { safeProxy in
            let safeInsets = safeProxy.safeAreaInsets
            GeometryReader { proxy in
                let containerSize = proxy.size
                let validSourceRect = resolvedSourceRect(in: containerSize)
                let targetRect = fittedRect(for: image.size, in: containerSize)
                let activeRect: CGRect = {
                    switch phase {
                    case .opening, .closing:
                        if let validSourceRect {
                            return validSourceRect
                        }
                        return CGRect(
                            x: targetRect.midX - targetRect.width * 0.46,
                            y: targetRect.midY - targetRect.height * 0.46,
                            width: targetRect.width * 0.92,
                            height: targetRect.height * 0.92
                        )
                    case .open:
                        return targetRect
                    }
                }()

                ZStack {
                    Color.black
                        .opacity(backdropOpacity)

                    if interactiveReady && phase == .open {
                        ZoomableImageScrollView(
                            image: image,
                            onSingleTap: {
                                withAnimation(.easeInOut(duration: 0.2)) {
                                    showsControls.toggle()
                                }
                            },
                            onDismissDragChanged: { translation in
                                dragOffset = translation
                            },
                            onDismissDragEnded: { translation, velocity in
                                if translation.height > 90 || velocity.y > 420 {
                                    performClose()
                                } else {
                                    withAnimation(.spring(response: 0.28, dampingFraction: 0.86)) {
                                        dragOffset = .zero
                                    }
                                }
                            }
                        )
                        .offset(dragOffset)
                        .scaleEffect(dragScale)
                    } else {
                        Image(uiImage: image)
                            .resizable()
                            .aspectRatio(contentMode: .fit)
                            .frame(width: max(1, activeRect.width), height: max(1, activeRect.height))
                            .position(
                                x: activeRect.midX + (phase == .open ? dragOffset.width : 0),
                                y: activeRect.midY + (phase == .open ? dragOffset.height : 0)
                            )
                            .scaleEffect(phase == .open ? dragScale : 1)
                            .opacity(validSourceRect == nil && phase != .open ? 0 : 1)
                    }

                    if showsControls && phase == .open && dragProgress < 0.12 {
                        controlsOverlay(safeAreaInsets: safeInsets)
                            .transition(.opacity)
                    }

                    if let localToast {
                        VStack {
                            ToastBanner(message: localToast)
                                .padding(.top, safeInsets.top + 12)
                                .allowsHitTesting(false)
                            Spacer()
                        }
                        .transition(.move(edge: .top).combined(with: .opacity))
                    }
                }
                .frame(width: containerSize.width, height: containerSize.height)
            }
            .ignoresSafeArea()
        }
        .statusBarHidden(onDismiss == nil && !showsControls)
        .sheet(item: $shareFileURL) { item in
            ReaderShareFileSheet(url: item.url)
        }
        .onAppear {
            guard onDismiss != nil else { return }
            if reduceMotion {
                phase = .open
                interactiveReady = true
                return
            }
            DispatchQueue.main.async {
                withAnimation(.spring(response: 0.34, dampingFraction: 0.86)) {
                    phase = .open
                }
            }
            transitionTask?.cancel()
            transitionTask = Task {
                try? await Task.sleep(for: .milliseconds(340))
                guard !Task.isCancelled, phase == .open else { return }
                interactiveReady = true
            }
        }
        .onDisappear {
            localToastTask?.cancel()
            transitionTask?.cancel()
        }
    }

    private func controlsOverlay(safeAreaInsets: EdgeInsets) -> some View {
        VStack(spacing: 0) {
            HStack {
                Spacer()
                Button {
                    performClose()
                } label: {
                    Image(systemName: "xmark")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(.white)
                        .frame(width: 40, height: 40)
                        .lightboxSurface(in: Circle())
                }
                .accessibilityLabel(bookDockText("关闭"))
            }
            .padding(.horizontal, 16)
            .padding(.top, safeAreaInsets.top + 12)

            Spacer()

            VStack(spacing: 12) {
                if let caption, !caption.isEmpty {
                    Text(caption)
                        .font(.footnote)
                        .foregroundStyle(.white.opacity(0.92))
                        .multilineTextAlignment(.center)
                        .lineLimit(3)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                        .lightboxSurface(in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                        .padding(.horizontal, 20)
                }

                HStack(spacing: 6) {
                    lightboxActionButton(
                        systemImage: "square.and.arrow.down",
                        label: bookDockText("保存图片"),
                        disabled: saving
                    ) {
                        Task { await saveImage() }
                    }

                    lightboxActionButton(
                        systemImage: justCopied ? "checkmark" : "doc.on.doc",
                        label: bookDockText("复制图片"),
                        tint: justCopied ? .green : .white
                    ) {
                        ReaderImageActions.copyToPasteboard(image)
                        justCopied = true
                        emitToast(.success, bookDockText("已复制图片"))
                        Task {
                            try? await Task.sleep(for: .seconds(1.5))
                            justCopied = false
                        }
                    }

                    lightboxActionButton(
                        systemImage: "square.and.arrow.up",
                        label: bookDockText("分享图片")
                    ) {
                        shareImage()
                    }
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .lightboxSurface(in: Capsule())
            }
            .padding(.bottom, safeAreaInsets.bottom + 20)
        }
    }

    private func performClose() {
        guard let onDismiss else {
            environmentDismiss()
            return
        }
        guard phase != .closing else { return }
        transitionTask?.cancel()
        if reduceMotion {
            interactiveReady = false
            onDismiss()
            return
        }
        // Swap from the scroll view back to the animatable Image layer at its current offset/scale
        // first, then animate it smoothly back to `sourceRect` on the next runloop tick.
        interactiveReady = false
        DispatchQueue.main.async {
            withAnimation(.spring(response: 0.28, dampingFraction: 0.88)) {
                phase = .closing
                dragOffset = .zero
            }
        }
        transitionTask = Task {
            try? await Task.sleep(for: .milliseconds(280))
            guard !Task.isCancelled else { return }
            onDismiss()
        }
    }

    private func resolvedSourceRect(in containerSize: CGSize) -> CGRect? {
        guard let sourceRect,
              sourceRect.width > 10,
              sourceRect.height > 10,
              containerSize.width > 0,
              containerSize.height > 0 else { return nil }
        let bounds = CGRect(origin: .zero, size: containerSize)
        guard sourceRect.intersects(bounds) else { return nil }
        return sourceRect
    }

    private func fittedRect(for imageSize: CGSize, in containerSize: CGSize) -> CGRect {
        guard imageSize.width > 0, imageSize.height > 0,
              containerSize.width > 0, containerSize.height > 0 else {
            return CGRect(origin: .zero, size: containerSize)
        }
        let ratio = min(containerSize.width / imageSize.width, containerSize.height / imageSize.height)
        let width = floor(imageSize.width * ratio)
        let height = floor(imageSize.height * ratio)
        return CGRect(
            x: (containerSize.width - width) * 0.5,
            y: (containerSize.height - height) * 0.5,
            width: width,
            height: height
        )
    }

    private func lightboxActionButton(
        systemImage: String,
        label: String,
        tint: Color = .white,
        disabled: Bool = false,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            Image(systemName: systemImage)
                .font(.system(size: 16, weight: .medium))
                .foregroundStyle(tint)
                .frame(width: 44, height: 36)
                .contentShape(Rectangle())
        }
        .disabled(disabled)
        .opacity(disabled ? 0.45 : 1)
        .accessibilityLabel(label)
    }

    private func saveImage() async {
        guard !saving else { return }
        saving = true
        defer { saving = false }
        switch await ReaderImageActions.saveToPhotos(data: imageData, image: image) {
        case .saved:
            emitToast(.success, bookDockText("已保存到相册"))
        case .permissionDenied:
            emitToast(.warning, bookDockText("需要相册写入权限才能保存图片"))
        case .failed:
            emitToast(.error, bookDockText("保存图片失败"))
        }
    }

    private func shareImage() {
        do {
            let url = try ReaderImageActions.writeTemporaryShareFile(
                data: imageData,
                image: image,
                mimeType: mimeType,
                fileName: suggestedFileName
            )
            shareFileURL = ReaderImageShareFile(url: url)
        } catch {
            emitToast(.error, bookDockText("保存图片失败"))
        }
    }

    private func emitToast(_ style: ToastMessage.Style, _ text: String) {
        if let onToast {
            onToast(style, text)
            return
        }
        localToastTask?.cancel()
        withAnimation(.easeInOut(duration: 0.2)) {
            localToast = ToastMessage(style: style, text: text)
        }
        localToastTask = Task {
            try? await Task.sleep(for: .seconds(2.2))
            guard !Task.isCancelled else { return }
            withAnimation(.easeInOut(duration: 0.2)) {
                localToast = nil
            }
        }
    }
}

struct ReaderImageShareFile: Identifiable {
    let id = UUID()
    let url: URL
}

private extension View {
    /// Elevated dark frosted surface that stays distinct both against pure black letterbox
    /// areas and over bright white areas of an illustration.
    @ViewBuilder
    func lightboxSurface<S: InsettableShape>(in shape: S) -> some View {
        if #available(iOS 26.0, *) {
            self
                .background(Color.white.opacity(0.10), in: shape)
                .glassEffect(.regular.interactive(), in: shape)
                .environment(\.colorScheme, .dark)
        } else {
            self
                .background(.thinMaterial, in: shape)
                .background(Color.white.opacity(0.12), in: shape)
                .overlay(shape.strokeBorder(Color.white.opacity(0.24), lineWidth: 0.66))
                .shadow(color: .black.opacity(0.45), radius: 10, y: 4)
                .environment(\.colorScheme, .dark)
        }
    }
}

private struct ZoomableImageScrollView: UIViewRepresentable {
    let image: UIImage
    let onSingleTap: () -> Void
    let onDismissDragChanged: (CGSize) -> Void
    let onDismissDragEnded: (CGSize, CGPoint) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(
            onSingleTap: onSingleTap,
            onDismissDragChanged: onDismissDragChanged,
            onDismissDragEnded: onDismissDragEnded
        )
    }

    func makeUIView(context: Context) -> ZoomContainerScrollView {
        let scrollView = ZoomContainerScrollView()
        scrollView.delegate = context.coordinator
        scrollView.minimumZoomScale = 1
        scrollView.maximumZoomScale = 4
        scrollView.bouncesZoom = true
        scrollView.showsVerticalScrollIndicator = false
        scrollView.showsHorizontalScrollIndicator = false
        scrollView.contentInsetAdjustmentBehavior = .never
        scrollView.backgroundColor = .clear
        scrollView.imageView.image = image

        let doubleTap = UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.handleDoubleTap(_:)))
        doubleTap.numberOfTapsRequired = 2
        scrollView.addGestureRecognizer(doubleTap)

        let singleTap = UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.handleSingleTap))
        singleTap.numberOfTapsRequired = 1
        singleTap.require(toFail: doubleTap)
        scrollView.addGestureRecognizer(singleTap)

        let dismissPan = UIPanGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.handleDismissPan(_:)))
        dismissPan.delegate = context.coordinator
        scrollView.addGestureRecognizer(dismissPan)

        context.coordinator.scrollView = scrollView
        context.coordinator.dismissPan = dismissPan
        return scrollView
    }

    func updateUIView(_ scrollView: ZoomContainerScrollView, context: Context) {
        context.coordinator.onSingleTap = onSingleTap
        context.coordinator.onDismissDragChanged = onDismissDragChanged
        context.coordinator.onDismissDragEnded = onDismissDragEnded
        if scrollView.imageView.image !== image {
            scrollView.setZoomScale(1, animated: false)
            scrollView.imageView.image = image
            scrollView.setNeedsLayout()
        }
    }

    final class Coordinator: NSObject, UIScrollViewDelegate, UIGestureRecognizerDelegate {
        var onSingleTap: () -> Void
        var onDismissDragChanged: (CGSize) -> Void
        var onDismissDragEnded: (CGSize, CGPoint) -> Void
        weak var scrollView: ZoomContainerScrollView?
        weak var dismissPan: UIPanGestureRecognizer?

        init(
            onSingleTap: @escaping () -> Void,
            onDismissDragChanged: @escaping (CGSize) -> Void,
            onDismissDragEnded: @escaping (CGSize, CGPoint) -> Void
        ) {
            self.onSingleTap = onSingleTap
            self.onDismissDragChanged = onDismissDragChanged
            self.onDismissDragEnded = onDismissDragEnded
        }

        func viewForZooming(in scrollView: UIScrollView) -> UIView? {
            (scrollView as? ZoomContainerScrollView)?.imageView
        }

        func scrollViewDidZoom(_ scrollView: UIScrollView) {
            (scrollView as? ZoomContainerScrollView)?.centerContent()
        }

        func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
            guard gestureRecognizer === dismissPan, let scrollView, let pan = gestureRecognizer as? UIPanGestureRecognizer else {
                return true
            }
            guard scrollView.zoomScale <= 1.01 else { return false }
            let velocity = pan.velocity(in: scrollView)
            return velocity.y > 0 && abs(velocity.y) > abs(velocity.x)
        }

        @objc func handleDismissPan(_ gesture: UIPanGestureRecognizer) {
            guard let view = gesture.view else { return }
            let translation = gesture.translation(in: view)
            switch gesture.state {
            case .began, .changed:
                let clamped = CGSize(width: translation.x, height: max(0, translation.y))
                onDismissDragChanged(clamped)
            case .ended, .cancelled, .failed:
                let velocity = gesture.velocity(in: view)
                let clamped = CGSize(width: translation.x, height: max(0, translation.y))
                onDismissDragEnded(clamped, velocity)
            default:
                break
            }
        }

        @objc func handleSingleTap() {
            onSingleTap()
        }

        @objc func handleDoubleTap(_ gesture: UITapGestureRecognizer) {
            guard let scrollView else { return }
            if scrollView.zoomScale > 1.05 {
                scrollView.setZoomScale(1, animated: true)
            } else {
                let targetScale: CGFloat = 2.5
                let point = gesture.location(in: scrollView.imageView)
                let width = scrollView.bounds.width / targetScale
                let height = scrollView.bounds.height / targetScale
                let zoomRect = CGRect(
                    x: point.x - width / 2,
                    y: point.y - height / 2,
                    width: width,
                    height: height
                )
                scrollView.zoom(to: zoomRect, animated: true)
            }
        }
    }
}

private final class ZoomContainerScrollView: UIScrollView {
    let imageView = UIImageView()
    private var lastBoundsSize: CGSize = .zero

    override init(frame: CGRect) {
        super.init(frame: frame)
        imageView.contentMode = .scaleAspectFit
        imageView.isUserInteractionEnabled = true
        addSubview(imageView)
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        guard bounds.size.width > 0, bounds.size.height > 0 else { return }
        if lastBoundsSize != bounds.size || (zoomScale == 1 && imageView.frame.size == .zero) {
            lastBoundsSize = bounds.size
            let fitted = fittedSize(for: imageView.image?.size ?? bounds.size, in: bounds.size)
            zoomScale = 1
            imageView.frame = CGRect(origin: .zero, size: fitted)
            contentSize = fitted
        }
        centerContent()
    }

    func centerContent() {
        let offsetX = max((bounds.width - contentSize.width) * 0.5, 0)
        let offsetY = max((bounds.height - contentSize.height) * 0.5, 0)
        imageView.center = CGPoint(x: contentSize.width * 0.5 + offsetX, y: contentSize.height * 0.5 + offsetY)
    }

    private func fittedSize(for imageSize: CGSize, in container: CGSize) -> CGSize {
        guard imageSize.width > 0, imageSize.height > 0 else { return container }
        let ratio = min(container.width / imageSize.width, container.height / imageSize.height)
        return CGSize(width: floor(imageSize.width * ratio), height: floor(imageSize.height * ratio))
    }
}

#Preview("大图查看 · 带图注") {
    let sample = UIGraphicsImageRenderer(size: CGSize(width: 600, height: 420)).image { ctx in
        UIColor.systemIndigo.setFill()
        ctx.fill(CGRect(x: 0, y: 0, width: 600, height: 420))
    }
    return ContentImageLightboxView(image: sample, caption: "插图 1 — 示例图注内容")
}

#Preview("大图查看 · 纯图") {
    let sample = UIGraphicsImageRenderer(size: CGSize(width: 420, height: 600)).image { ctx in
        UIColor.systemTeal.setFill()
        ctx.fill(CGRect(x: 0, y: 0, width: 420, height: 600))
    }
    return ContentImageLightboxView(image: sample)
}
