import LinkPresentation
import Photos
import SwiftUI
import UIKit

struct ReaderShareSheet: View {
    let source: ReaderShareSource
    let server: BookDockServer?

    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @State private var prefs = ShareCardPrefs.load()
    @State private var fontOptions: [ShareCardFontOption] = ShareCardFontResolver.defaultOptions
    @State private var resolvedFontName: String?
    @State private var resolvedAvatarImage: UIImage?
    @State private var previewWidth: CGFloat = 0
    @State private var previewViewportHeight: CGFloat = 0
    @State private var cardHeight: CGFloat = 340
    @State private var sharingItem: ShareableCardFile?
    @State private var errorMessage: String?
    @State private var needsPhotosPermission = false
    @State private var copiedText = false
    @State private var savingImage = false
    @State private var savedImage = false
    @State private var exportingShare = false
    @State private var selectionFeedbackTrigger = 0
    @State private var successFeedbackTrigger = 0

    init(source: ReaderShareSource, server: BookDockServer? = nil) {
        self.source = source
        self.server = server
        let initialAvatar: UIImage?
        if let local = source.avatarImage {
            initialAvatar = local
        } else if let key = source.avatarKey, !key.isEmpty, let account = server?.account {
            let scopedKey = AccountAvatarCache.shared.cacheKey(for: key, account: account)
            initialAvatar = AccountAvatarCache.shared.image(for: scopedKey)
        } else {
            initialAvatar = nil
        }
        _resolvedAvatarImage = State(initialValue: initialAvatar)
    }

    private var selectedFontLabel: String {
        fontOptions.first(where: { $0.id == prefs.fontId })?.name ?? bookDockText("系统字体")
    }

    private var previewScale: CGFloat {
        let available = max(240, previewWidth - 32)
        return min(1, available / ShareCardCanonicalWidth)
    }

    private var scaledCardWidth: CGFloat {
        ShareCardCanonicalWidth * previewScale
    }

    private var scaledCardHeight: CGFloat {
        max(1, cardHeight * previewScale)
    }

    private var exportBusy: Bool {
        savingImage || exportingShare
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                previewScroll
                errorBanner
                controlDock
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle(bookDockText("书摘"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button {
                        copyText()
                    } label: {
                        Label(
                            copiedText ? bookDockText("已复制") : bookDockText("复制文字"),
                            systemImage: copiedText ? "checkmark" : "doc.on.doc"
                        )
                        .font(.subheadline)
                    }
                    .tint(.primary)
                }

                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("完成")) {
                        dismiss()
                    }
                    .fontWeight(.semibold)
                    .tint(.primary)
                }
            }
            .onChange(of: prefs) { _, updated in
                updated.save()
                savedImage = false
            }
            .task {
                let loaded = ShareCardFontResolver.loadOptions(server: server)
                fontOptions = loaded
                if !loaded.contains(where: { $0.id == prefs.fontId }), let first = loaded.first {
                    prefs.fontId = first.id
                }
            }
            .task(id: prefs.fontId) {
                resolvedFontName = await ShareCardFontResolver.resolveCustomFontName(for: prefs.fontId, server: server)
            }
            .task(id: source.avatarKey) {
                if let local = source.avatarImage {
                    resolvedAvatarImage = local
                    return
                }
                guard let key = source.avatarKey, !key.isEmpty, let server else {
                    resolvedAvatarImage = nil
                    return
                }
                if let image = await AccountAvatarCache.shared.load(key: key, server: server), !Task.isCancelled {
                    resolvedAvatarImage = image
                }
            }
        }
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
        .sensoryFeedback(.selection, trigger: selectionFeedbackTrigger)
        .sensoryFeedback(.success, trigger: successFeedbackTrigger)
        .sheet(item: $sharingItem) { item in
            ShareActivitySheet(item: item) {
                item.cleanup()
                sharingItem = nil
            }
        }
    }

    private var previewScroll: some View {
        ScrollView {
            VStack(spacing: 0) {
                ShareCardCanvas(
                    source: source,
                    prefs: prefs,
                    resolvedFontName: resolvedFontName,
                    resolvedAvatarImage: resolvedAvatarImage
                )
                .frame(width: ShareCardCanonicalWidth)
                .fixedSize(horizontal: false, vertical: true)
                .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
                .onGeometryChange(for: CGFloat.self) { proxy in
                    proxy.size.height
                } action: { height in
                    if height > 1, abs(height - cardHeight) > 1 {
                        cardHeight = height
                    }
                }
                .scaleEffect(previewScale, anchor: .top)
                .frame(width: scaledCardWidth, height: scaledCardHeight, alignment: .top)
                .shadow(color: .black.opacity(0.12), radius: 18, y: 8)
                .animation(.snappy(duration: 0.2), value: prefs)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 20)
            .frame(maxWidth: .infinity, minHeight: previewViewportHeight, alignment: .center)
        }
        .onGeometryChange(for: CGSize.self) { proxy in
            proxy.size
        } action: { size in
            if abs(size.width - previewWidth) > 1 {
                previewWidth = size.width
            }
            if abs(size.height - previewViewportHeight) > 1 {
                previewViewportHeight = size.height
            }
        }
    }

    @ViewBuilder
    private var errorBanner: some View {
        if let errorMessage {
            HStack(spacing: 8) {
                Text(errorMessage)
                    .font(.footnote)
                    .foregroundStyle(.red)
                    .lineLimit(2)
                if needsPhotosPermission {
                    Spacer(minLength: 4)
                    Button(bookDockText("前往设置")) {
                        if let settingsURL = URL(string: UIApplication.openSettingsURLString) {
                            openURL(settingsURL)
                        }
                    }
                    .font(.footnote.weight(.medium))
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 16)
            .padding(.vertical, 8)
            .background(Color(.secondarySystemGroupedBackground))
            .overlay(alignment: .top) {
                Divider()
            }
        }
    }

    private var controlDock: some View {
        VStack(spacing: 12) {
            templatePickerRow
            styleAndColorRow
            actionButtonRow
        }
        .padding(.top, 12)
        .padding(.bottom, 12)
        .background(.bar)
        .overlay(alignment: .top) {
            Divider()
        }
    }

    private var templatePickerRow: some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(ShareCardTemplate.allCases) { template in
                        templatePill(template)
                            .id(template)
                    }
                }
                .padding(.horizontal, 16)
            }
            .onAppear {
                proxy.scrollTo(prefs.template, anchor: .center)
            }
            .onChange(of: prefs.template) { _, next in
                withAnimation(.snappy(duration: 0.2)) {
                    proxy.scrollTo(next, anchor: .center)
                }
            }
        }
    }

    private func templatePill(_ template: ShareCardTemplate) -> some View {
        let active = prefs.template == template
        return Button {
            guard prefs.template != template else { return }
            prefs.template = template
            selectionFeedbackTrigger += 1
        } label: {
            Text(template.label)
                .font(.subheadline.weight(active ? .semibold : .medium))
                .foregroundStyle(active ? Color.white : Color.primary)
                .padding(.horizontal, 14)
                .padding(.vertical, 7)
                .background(
                    active ? Color.accentColor : Color(.secondarySystemFill),
                    in: Capsule()
                )
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(active ? .isSelected : [])
    }

    private var styleAndColorRow: some View {
        HStack(spacing: 10) {
            ScrollViewReader { proxy in
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 9) {
                        ForEach(ShareCardBackground.allCases) { bg in
                            backgroundSwatch(bg)
                                .id(bg)
                        }
                    }
                    .padding(.vertical, 2)
                }
                .onAppear {
                    proxy.scrollTo(prefs.background, anchor: .center)
                }
                .onChange(of: prefs.background) { _, next in
                    withAnimation(.snappy(duration: 0.2)) {
                        proxy.scrollTo(next, anchor: .center)
                    }
                }
            }

            Divider()
                .frame(height: 20)

            fontMenu
            brandMenu
        }
        .padding(.horizontal, 16)
    }

    private func backgroundSwatch(_ bg: ShareCardBackground) -> some View {
        let selected = prefs.background == bg
        return Button {
            guard prefs.background != bg else { return }
            prefs.background = bg
            selectionFeedbackTrigger += 1
        } label: {
            ZStack {
                Circle()
                    .fill(bg.palette.bg)
                    .frame(width: 26, height: 26)
                    .overlay(
                        Circle()
                            .strokeBorder(
                                Color.primary.opacity(bg.isDark ? 0.32 : 0.16),
                                lineWidth: 0.9
                            )
                    )
                if selected {
                    Image(systemName: "checkmark")
                        .font(.system(size: 11, weight: .bold))
                        .foregroundStyle(bg.isDark ? Color.white : Color(red: 0.11, green: 0.10, blue: 0.09))
                }
            }
            .padding(3)
            .overlay(
                Circle()
                    .strokeBorder(selected ? Color.accentColor : Color.clear, lineWidth: 2)
            )
        }
        .buttonStyle(.plain)
        .accessibilityLabel(bg.label)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    private var fontMenu: some View {
        Menu {
            ForEach(fontOptions) { option in
                Button {
                    prefs.fontId = option.id
                } label: {
                    if prefs.fontId == option.id {
                        Label(option.name, systemImage: "checkmark")
                    } else {
                        Text(option.name)
                    }
                }
            }
        } label: {
            HStack(spacing: 4) {
                Image(systemName: "textformat")
                    .font(.caption.weight(.semibold))
                Text(selectedFontLabel)
                    .font(.caption.weight(.medium))
                    .lineLimit(1)
            }
            .foregroundStyle(.primary)
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
            .background(Color(.secondarySystemFill), in: Capsule())
        }
        .tint(.primary)
        .accessibilityLabel(bookDockText("字体"))
    }

    private var brandMenu: some View {
        Menu {
            ForEach(ShareCardBrand.allCases) { brand in
                Button {
                    prefs.brand = brand
                } label: {
                    if prefs.brand == brand {
                        Label(brand.label, systemImage: "checkmark")
                    } else {
                        Text(brand.label)
                    }
                }
            }
        } label: {
            HStack(spacing: 4) {
                Image(systemName: "seal")
                    .font(.caption.weight(.semibold))
                Text(prefs.brand.shortLabel)
                    .font(.caption.weight(.medium))
                    .lineLimit(1)
            }
            .foregroundStyle(.primary)
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
            .background(Color(.secondarySystemFill), in: Capsule())
        }
        .tint(.primary)
        .accessibilityLabel(bookDockText("水印"))
    }

    private var actionButtonRow: some View {
        HStack(spacing: 12) {
            Button {
                Task { await saveImageToPhotos() }
            } label: {
                Group {
                    if savingImage {
                        ProgressView()
                            .controlSize(.small)
                    } else {
                        Label(
                            savedImage ? bookDockText("已保存") : bookDockText("保存图片"),
                            systemImage: savedImage ? "checkmark" : "square.and.arrow.down"
                        )
                    }
                }
                .frame(maxWidth: .infinity)
            }
            .buttonStyle(.bordered)
            .tint(.primary)
            .controlSize(.large)
            .disabled(exportBusy)

            Button {
                exportAndShareImage()
            } label: {
                Group {
                    if exportingShare {
                        ProgressView()
                            .tint(.white)
                            .controlSize(.small)
                    } else {
                        Label(bookDockText("分享图片"), systemImage: "square.and.arrow.up")
                    }
                }
                .frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent)
            .tint(.blue)
            .controlSize(.large)
            .disabled(exportBusy)
        }
        .padding(.horizontal, 16)
    }

    private func copyText() {
        UIPasteboard.general.string = source.text
        copiedText = true
        successFeedbackTrigger += 1
        Task {
            try? await Task.sleep(for: .seconds(1.6))
            copiedText = false
        }
    }

    @MainActor
    private func renderExportCard() -> (image: UIImage, png: Data)? {
        let exportView = ShareCardCanvas(
            source: source,
            prefs: prefs,
            resolvedFontName: resolvedFontName,
            resolvedAvatarImage: resolvedAvatarImage
        )
        .frame(width: ShareCardCanonicalWidth)
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))

        let renderer = ImageRenderer(content: exportView)
        renderer.scale = 3
        guard let image = renderer.uiImage, let png = image.pngData() else {
            return nil
        }
        return (image, png)
    }

    @MainActor
    private func saveImageToPhotos() async {
        guard !exportBusy else { return }
        errorMessage = nil
        needsPhotosPermission = false
        savingImage = true
        defer { savingImage = false }

        guard let rendered = renderExportCard() else {
            errorMessage = bookDockText("无法生成分享卡片")
            return
        }

        let status = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
        guard status == .authorized || status == .limited else {
            needsPhotosPermission = true
            errorMessage = bookDockText("需要相册写入权限才能保存图片")
            return
        }

        do {
            try await PHPhotoLibrary.shared().performChanges {
                let request = PHAssetCreationRequest.forAsset()
                request.addResource(with: .photo, data: rendered.png, options: nil)
            }
            savedImage = true
            successFeedbackTrigger += 1
            Task {
                try? await Task.sleep(for: .seconds(1.8))
                savedImage = false
            }
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    @MainActor
    private func exportAndShareImage() {
        guard !exportBusy else { return }
        errorMessage = nil
        needsPhotosPermission = false
        exportingShare = true
        defer { exportingShare = false }

        guard let rendered = renderExportCard() else {
            errorMessage = bookDockText("无法生成分享卡片")
            return
        }
        do {
            let fileName = source.exportFileName()
            let url = try ReaderShareCard(png: rendered.png, fileName: fileName).writeTemporaryFile()
            sharingItem = ShareableCardFile(url: url, title: source.title, thumbnail: rendered.image)
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}

private struct ShareableCardFile: Identifiable {
    let id = UUID()
    let url: URL
    let title: String
    let thumbnail: UIImage

    func cleanup() {
        let dir = url.deletingLastPathComponent()
        try? FileManager.default.removeItem(at: dir)
    }
}

private final class ShareCardActivityItemSource: NSObject, UIActivityItemSource {
    private let item: ShareableCardFile

    init(item: ShareableCardFile) {
        self.item = item
    }

    func activityViewControllerPlaceholderItem(_ activityViewController: UIActivityViewController) -> Any {
        item.url
    }

    func activityViewController(
        _ activityViewController: UIActivityViewController,
        itemForActivityType activityType: UIActivity.ActivityType?
    ) -> Any? {
        item.url
    }

    func activityViewControllerLinkMetadata(_ activityViewController: UIActivityViewController) -> LPLinkMetadata? {
        let metadata = LPLinkMetadata()
        metadata.title = item.title
        metadata.originalURL = item.url
        metadata.iconProvider = NSItemProvider(object: item.thumbnail)
        return metadata
    }
}

private struct ShareActivitySheet: UIViewControllerRepresentable {
    let item: ShareableCardFile
    let onComplete: () -> Void

    func makeUIViewController(context: Context) -> UIActivityViewController {
        let source = ShareCardActivityItemSource(item: item)
        let controller = UIActivityViewController(activityItems: [source], applicationActivities: nil)
        controller.completionWithItemsHandler = { _, _, _, _ in
            onComplete()
        }
        return controller
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

#Preview("Share Card - Idea") {
    ReaderShareSheet(
        source: ReaderShareSource(
            title: "三体Ⅱ·黑暗森林",
            author: "刘慈欣",
            chapter: "上部",
            excerpt: "给岁月以文明，而不是给文明以岁月。",
            note: "大低谷纪念碑上的铭文，也是全书最动人的一句话。",
            authorName: "书坞读者",
            createdAt: 1_764_345_600_000
        )
    )
}

#Preview("Share Card - Excerpt") {
    ReaderShareSheet(
        source: ReaderShareSource(
            title: "三体Ⅱ·黑暗森林",
            author: "刘慈欣",
            chapter: "第一章 科学边界",
            excerpt: "给岁月以文明，而不是给文明以岁月。\n\n弱小和无知不是生存的障碍，傲慢才是。"
        )
    )
}

#Preview("Share Card - Long Text (Dark)") {
    ReaderShareSheet(
        source: ReaderShareSource(
            title: "人类群星闪耀时",
            author: "斯蒂芬·茨威格",
            chapter: "滑铁卢的一分钟",
            excerpt: String(repeating: "一个人生命中最大的幸运，莫过于在他的人生中途，即在他年富力强时发现了自己的人生使命。", count: 16),
            authorName: "本机读者",
            createdAt: 1_764_345_600_000
        )
    )
    .preferredColorScheme(.dark)
}
